package de.dennisguse.opentracks.ui.screens

import androidx.compose.ui.graphics.RectangleShape
import android.location.Geocoder
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.filled.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AttachMoney
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.EditLocationAlt
import androidx.compose.material.icons.filled.LocalGasStation
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import de.dennisguse.opentracks.ui.components.CarMapView
import de.dennisguse.opentracks.ui.components.FuelEntrySheet
import de.dennisguse.opentracks.ui.components.LocationPickerMapDialog
import de.dennisguse.opentracks.ui.model.FuelItem
import de.dennisguse.opentracks.ui.model.MapMarkerItem
import de.dennisguse.opentracks.ui.theme.*
import de.dennisguse.opentracks.util.FuelEfficiencyCalculator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun FuelScreen(
    fuelEntries: List<FuelItem>,
    tankCapacityLiters: Double = 50.0,
    currentGps: Pair<Double, Double>? = null,
    currentVehicleOdometer: Double = 0.0,
    /** The car's ethanol/gasoline km/L ratio (Ajustes / pump); null hides the comparison. */
    fuelRatio: de.dennisguse.opentracks.util.FuelChoice.Ratio? = null,
    onAddFuel: (
        station: String,
        liters: Double,
        price: Double,
        total: Double,
        odo: Double,
        notes: String,
        isFullTank: Boolean,
        fuelType: String,
        latitude: Double?,
        longitude: Double?
    ) -> Unit,
    onUpdateFuelLocation: (entryId: Long, latitude: Double, longitude: Double) -> Unit = { _, _, _ -> },
    onUpdateFuel: ((id: Long, station: String, liters: Double, price: Double, total: Double, odo: Double, notes: String, isFull: Boolean, fuelType: String) -> Unit)? = null,
    onDeleteFuel: ((id: Long) -> Unit)? = null,
    defaultFuelType: String = "Gasolina Comum",
    /** Liters that would fill the tank now, for the form's "Completar" shortcut. */
    litersToFill: Double? = null,
    /** Opens the form right away (the dashboard's "Registrar abastecimento" button). */
    openAddForm: Boolean = false,
    onAddFormOpened: () -> Unit = {}
) {
    val context = LocalContext.current
    var showAddDialog by remember { mutableStateOf(false) }
    LaunchedEffect(openAddForm) {
        if (openAddForm) {
            showAddDialog = true
            onAddFormOpened()
        }
    }
    var showAllStationsMap by remember { mutableStateOf(false) }

    // State for picking/editing location of an EXISTING fuel entry ("depois do abastecimento")
    var editingLocationEntry by remember { mutableStateOf<FuelItem?>(null) }
    var editingFuelEntry by remember { mutableStateOf<FuelItem?>(null) }
    var deletingFuelEntry by remember { mutableStateOf<FuelItem?>(null) }

    // Filter states
    var selectedFuelTypeFilter by remember { mutableStateOf("Todos") }
    var selectedTankStateFilter by remember { mutableStateOf("Todos") } // "Todos", "Cheio", "Parcial"

    val filteredEntries = remember(fuelEntries, selectedFuelTypeFilter, selectedTankStateFilter) {
        fuelEntries.filter { item ->
            val matchFuel = selectedFuelTypeFilter == "Todos" || item.fuelType.equals(selectedFuelTypeFilter, ignoreCase = true)
            val matchTank = when (selectedTankStateFilter) {
                "Cheio" -> item.isFullTank
                "Parcial" -> !item.isFullTank
                else -> true
            }
            matchFuel && matchTank
        }
    }

    val totalSpent = filteredEntries.sumOf { it.totalCost }
    val totalLiters = filteredEntries.sumOf { it.liters }
    val efficiencyStats = remember(fuelEntries, tankCapacityLiters) {
        FuelEfficiencyCalculator.calculateStats(fuelEntries, tankCapacityLiters)
    }
    val fillStats = remember(fuelEntries) { FuelEfficiencyCalculator.perFill(fuelEntries) }
    val avgKmPerFill = remember(fillStats) { FuelEfficiencyCalculator.averageKmPerFill(fillStats) }
    // the newest fill with an odometer: "rodados desde então" uses the current odometer
    val newestFillId = remember(fuelEntries) { fuelEntries.filter { it.odometerKm > 0 }.maxByOrNull { it.odometerKm }?.id }

    val stationsWithLocation = remember(filteredEntries) {
        filteredEntries.filter { it.latitude != null && it.longitude != null }
    }

    // 1. Dialog to pick/edit location of an existing fuel entry ("Depois do abastecimento")
    editingLocationEntry?.let { entry ->
        LocationPickerMapDialog(
            title = entry.stationName.ifBlank { "Posto de Combustível" },
            initialLat = entry.latitude ?: currentGps?.first ?: -23.5672,
            initialLon = entry.longitude ?: currentGps?.second ?: -46.6685,
            currentGps = currentGps,
            onConfirm = { lat, lon ->
                onUpdateFuelLocation(entry.id, lat, lon)
                editingLocationEntry = null
            },
            onDismiss = { editingLocationEntry = null }
        )
    }

    // 2. Full-screen Map showing all fueled gas stations with coordinates
    if (showAllStationsMap) {
        val sdf = SimpleDateFormat("dd/MM/yyyy", Locale.getDefault())
        val markers = remember(stationsWithLocation) {
            stationsWithLocation.map { item ->
                MapMarkerItem(
                    lat = item.latitude!!,
                    lon = item.longitude!!,
                    title = "${item.stationName} (${item.fuelType})",
                    snippet = String.format(
                        Locale.getDefault(),
                        "R$ %.2f/L • %.1f L • %s",
                        item.pricePerLiter,
                        item.liters,
                        sdf.format(Date(item.dateTime))
                    )
                )
            }
        }

        Dialog(
            onDismissRequest = { showAllStationsMap = false },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(CyberInk)
                    .statusBarsPadding()
                    .navigationBarsPadding()
            ) {
                CarMapView(
                    extraMarkers = markers,
                    currentLocation = currentGps,
                    modifier = Modifier.fillMaxSize()
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp)
                        .clip(RectangleShape)
                        .background(CyberPanelRaised.copy(alpha = 0.95f))
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = "Mapa de Postos Abastecidos",
                            color = TextPrimary,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "${markers.size} abastecimento(s) com localização no mapa",
                            color = CyberCyan,
                            fontSize = 12.sp
                        )
                    }
                    IconButton(onClick = { showAllStationsMap = false }) {
                        Icon(Icons.Default.Close, contentDescription = "Fechar", tint = TextPrimary)
                    }
                }
            }
        }
    }

    // 3. Fuel-up form: any two of total / price per liter / liters
    if (showAddDialog) {
        val defaultOdo = remember(currentVehicleOdometer, fuelEntries) {
            if (currentVehicleOdometer > 0) currentVehicleOdometer.toInt().toString()
            else fuelEntries.map { it.odometerKm }.filter { it > 0 }.maxOrNull()?.toInt()?.toString() ?: ""
        }
        FuelEntrySheet(
            history = fuelEntries,
            defaultFuelType = defaultFuelType,
            defaultOdometer = defaultOdo,
            litersToFill = litersToFill,
            currentGps = currentGps,
            onSave = { station, liters, price, total, odo, notes, isFull, fuelType, lat, lon ->
                onAddFuel(station, liters, price, total, odo, notes, isFull, fuelType, lat, lon)
                showAddDialog = false
            },
            onDismiss = { showAddDialog = false },
            fuelRatio = fuelRatio
        )
    }

    if (editingFuelEntry != null) {
        val entry = editingFuelEntry!!
        EditFuelEntryDialog(
            entry = entry,
            onConfirm = { newStation, newLiters, newPrice, newTotal, newOdo, newNotes, newIsFull, newType ->
                onUpdateFuel?.invoke(entry.id, newStation, newLiters, newPrice, newTotal, newOdo, newNotes, newIsFull, newType)
                editingFuelEntry = null
            },
            onDismiss = { editingFuelEntry = null }
        )
    }

    if (deletingFuelEntry != null) {
        val entry = deletingFuelEntry!!
        AlertDialog(
            onDismissRequest = { deletingFuelEntry = null },
            title = {
                Text("Excluir Abastecimento", fontWeight = FontWeight.Bold, color = CyberRed)
            },
            text = {
                Text("Deseja realmente excluir o abastecimento no ${entry.stationName}?", color = TextPrimary)
            },
            confirmButton = {
                Button(
                    shape = RectangleShape,
                    onClick = {
                        val id = entry.id
                        deletingFuelEntry = null
                        onDeleteFuel?.invoke(id)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = CyberRed)
                ) {
                    Text("Excluir", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(shape = RectangleShape, onClick = { deletingFuelEntry = null }) {
                    Text("Cancelar", color = TextSecondary)
                }
            },
            containerColor = CyberPanelRaised
        )
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(CyberInk)
            .padding(horizontal = 16.dp),
        contentPadding = PaddingValues(top = 16.dp, bottom = 120.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Header
        item {
            Column {
                Text(
                    text = "ABASTECIMENTOS",
                    style = displayStyle(40),
                    color = CyberAcid
                )
                Text(
                    text = "// " + "Consumo real (tanque cheio e parcial) • Tanque máx: ${tankCapacityLiters.toInt()}L".uppercase(),
                    style = EyebrowStyle,
                    color = TextSecondary
                )
            }
        }

        // Efficiency Summary Card
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    MetricCard(
                        title = "Consumo Real Médio",
                        value = if (efficiencyStats.fullTankCyclesCount > 0) String.format(Locale.getDefault(), "%.1f km/L", efficiencyStats.averageKmL) else "—",  // needs two full tanks
                        icon = Icons.Default.LocalGasStation,
                        tint = CyberGreen,
                        modifier = Modifier.weight(1f)
                    )
                    MetricCard(
                        title = "Custo Médio / Km",
                        value = if (efficiencyStats.fullTankCyclesCount > 0) String.format(Locale.getDefault(), "R$ %.2f /km", efficiencyStats.averageCostPerKm) else "—",
                        icon = Icons.Default.AttachMoney,
                        tint = CyberAcid,
                        modifier = Modifier.weight(1f)
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    MetricCard(
                        title = "Gasto Filtrado",
                        value = String.format(Locale.getDefault(), "R$ %.2f", totalSpent),
                        icon = Icons.Default.AttachMoney,
                        tint = CyberOrange,
                        modifier = Modifier.weight(1f)
                    )
                    MetricCard(
                        title = "Litros Filtrados",
                        value = String.format(Locale.getDefault(), "%.1f L", totalLiters),
                        icon = Icons.Default.Speed,
                        tint = CyberCyan,
                        modifier = Modifier.weight(1f)
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    MetricCard(
                        title = "Km/abastec.",
                        value = avgKmPerFill?.let { String.format(Locale.getDefault(), "%.0f km", it) } ?: "—",
                        icon = Icons.Default.Route,
                        tint = CyberPink,
                        modifier = Modifier.weight(1f)
                    )
                    MetricCard(
                        title = "Último tanque",
                        value = efficiencyStats.lastRecordedKmL?.let { String.format(Locale.getDefault(), "%.1f km/L", it) } ?: "—",
                        icon = Icons.Default.LocalGasStation,
                        tint = CyberGreen,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // Ethanol or gasoline, with this car's ratio
        if (fuelRatio != null) {
            item {
                val choice = de.dennisguse.opentracks.util.FuelChoice
                val gas = choice.lastPrice(fuelEntries, de.dennisguse.opentracks.util.FuelFamily.GASOLINA)
                val eth = choice.lastPrice(fuelEntries, de.dennisguse.opentracks.util.FuelFamily.ETANOL)
                val pct = (fuelRatio.ratio * 100).toInt()
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(CyberPanel)
                        .border(1.dp, CyberAcid.copy(alpha = 0.5f), RectangleShape)
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text("ETANOL OU GASOLINA?", style = EyebrowStyle, color = CyberAcid)
                    Text(
                        if (fuelRatio.isMeasured) "No seu carro o etanol rende $pct% da gasolina: compensa quando custar até $pct% do preço dela."
                        else "Num Etios flex o etanol rende cerca de $pct% da gasolina: compensa quando custar até $pct% do preço dela.",
                        color = TextPrimary, fontSize = 13.sp
                    )
                    gas?.let {
                        Text(
                            String.format(Locale.getDefault(), "Gasolina a R$ %.2f → etanol compensa até R$ %.2f", it, choice.ethanolBreakEven(it, fuelRatio)),
                            style = monoStyle(12, FontWeight.SemiBold), color = CyberGreen
                        )
                    }
                    val verdict = if (gas != null && eth != null) choice.compare(gas, eth, fuelRatio) else null
                    verdict?.let { v ->
                        Text(
                            String.format(Locale.getDefault(), "Pelos últimos preços: %s sai R$ %.2f mais barato a cada 100 km", v.cheaper.label.lowercase(), v.savingPer100Km),
                            color = TextSecondary, fontSize = 12.sp
                        )
                    }
                    Text(
                        if (fuelRatio.isMeasured) "Medido nos seus tanques cheios de cada combustível."
                        else "Valor típico. Vira o do seu carro depois de dois tanques cheios de etanol seguidos.",
                        color = TextTertiary, fontSize = 11.sp
                    )
                }
            }
        }

        // Explanation Card
        item {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RectangleShape)
                    .background(CyberPanelRaised)
                    .border(1.dp, CyberLineSubtle, RectangleShape)
                    .padding(12.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("💡", fontSize = 16.sp)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Abastecimentos parciais acumulam litros até o próximo tanque cheio. O app sugere automaticamente nomes de postos e odômetro!",
                        color = TextSecondary,
                        fontSize = 11.sp,
                        lineHeight = 15.sp
                    )
                }
            }
        }

        // Filter 1: By Fuel Type
        item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Filtrar por Combustível:", color = TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                val fuelFilters = listOf("Todos", "Gasolina Comum", "Gasolina Aditivada", "Etanol", "Diesel")
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(fuelFilters) { ft ->
                        val isSel = ft == selectedFuelTypeFilter
                        FilterChip(
                            selected = isSel,
                            onClick = { selectedFuelTypeFilter = ft },
                            label = { Text(ft, fontSize = 12.sp) },
                            shape = RectangleShape,
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = CyberAcid,
                                selectedLabelColor = CyberOnAcid,
                                selectedLeadingIconColor = CyberOnAcid,
                                containerColor = CyberPanel,
                                labelColor = TextSecondary
                            ),
                            border = null
                        )
                    }
                }
            }
        }

        // Filter 2: By Tank Fill Type
        item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Filtrar por Tipo de Tanque:", color = TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                val tankFilters = listOf("Todos" to "Todos", "Cheio" to "🟢 Tanque Cheio", "Parcial" to "🟡 Parcial")
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(tankFilters) { (key, label) ->
                        val isSel = key == selectedTankStateFilter
                        FilterChip(
                            selected = isSel,
                            onClick = { selectedTankStateFilter = key },
                            label = { Text(label, fontSize = 12.sp) },
                            shape = RectangleShape,
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = CyberAcid,
                                selectedLabelColor = CyberOnAcid,
                                selectedLeadingIconColor = CyberOnAcid,
                                containerColor = CyberPanel,
                                labelColor = TextSecondary
                            ),
                            border = null
                        )
                    }
                }
            }
        }

        // Action Buttons: Add Fuel + View Fuel Stations Map
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = { showAddDialog = true },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp),
                    shape = RectangleShape,
                    colors = ButtonDefaults.buttonColors(containerColor = CyberMagenta)
                ) {
                    Icon(
                        imageVector = Icons.Default.Add,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Registrar Novo Abastecimento",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                if (stationsWithLocation.isNotEmpty()) {
                    OutlinedButton(
                        onClick = { showAllStationsMap = true },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp),
                        shape = RectangleShape,
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = CyberCyan)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Map,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                            tint = CyberCyan
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Ver Postos Abastecidos no Mapa (${stationsWithLocation.size})",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            color = CyberCyan
                        )
                    }
                }
            }
        }

        // Entries List
        if (filteredEntries.isEmpty()) {
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RectangleShape)
                        .background(CyberPanel)
                        .padding(32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "Nenhum abastecimento encontrado para os filtros selecionados.",
                        color = TextSecondary,
                        fontSize = 14.sp
                    )
                }
            }
        } else {
            val sdf = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault())
            itemsIndexed(filteredEntries) { _, entry ->
                val hasLoc = entry.latitude != null && entry.longitude != null

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RectangleShape)
                        .background(CyberPanel)
                        .border(1.dp, CyberLineSubtle, RectangleShape)
                        .padding(14.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = entry.stationName,
                                    color = TextPrimary,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 15.sp,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                if (onUpdateFuel != null) {
                                    Spacer(modifier = Modifier.width(6.dp))
                                    IconButton(
                                        onClick = { editingFuelEntry = entry },
                                        modifier = Modifier.size(26.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Edit,
                                            contentDescription = "Editar Posto",
                                            tint = CyberAcid,
                                            modifier = Modifier.size(15.dp)
                                        )
                                    }
                                }
                                if (onDeleteFuel != null) {
                                    IconButton(
                                        onClick = { deletingFuelEntry = entry },
                                        modifier = Modifier.size(26.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Delete,
                                            contentDescription = "Excluir Abastecimento",
                                            tint = CyberRed,
                                            modifier = Modifier.size(15.dp)
                                        )
                                    }
                                }
                            }
                            Text(
                                text = sdf.format(Date(entry.dateTime)),
                                color = TextSecondary,
                                fontSize = 12.sp
                            )
                        }

                        // Badges: Fuel Type and Full Tank vs Partial
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Box(
                                modifier = Modifier
                                    .clip(RectangleShape)
                                    .background(CyberPanelRaised)
                                    .padding(horizontal = 8.dp, vertical = 3.dp)
                            ) {
                                Text(
                                    text = entry.fuelType,
                                    color = CyberCyan,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }

                            Box(
                                modifier = Modifier
                                    .clip(RectangleShape)
                                    .background(if (entry.isFullTank) CyberGreen.copy(alpha = 0.15f) else CyberOrange.copy(alpha = 0.15f))
                                    .padding(horizontal = 8.dp, vertical = 3.dp)
                            ) {
                                Text(
                                    text = if (entry.isFullTank) "🟢 Tanque Cheio" else "🟡 Abastecimento Parcial",
                                    color = if (entry.isFullTank) CyberGreen else CyberOrange,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${String.format(Locale.getDefault(), "%.1f", entry.liters)} L • R$ ${String.format(Locale.getDefault(), "%.2f", entry.pricePerLiter)}/L",
                                color = TextSecondary,
                                fontSize = 13.sp
                            )
                            Text(
                                text = String.format(Locale.getDefault(), "R$ %.2f", entry.totalCost),
                                color = CyberGreen,
                                fontWeight = FontWeight.Bold,
                                fontSize = 16.sp
                            )
                        }

                        if (entry.odometerKm > 0) {
                            Text(
                                text = "Odômetro: ${String.format(Locale.getDefault(), "%.0f", entry.odometerKm)} km",
                                color = TextTertiary,
                                fontSize = 12.sp
                            )
                        }

                        // Distance and consumption of this fill-up
                        val stat = fillStats[entry.id]
                        val sinceNow = if (entry.id == newestFillId) (currentVehicleOdometer - entry.odometerKm).takeIf { it >= 1 } else null
                        if (stat?.kmSincePrevious != null || stat?.cycleKmL != null || sinceNow != null) {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                stat?.kmSincePrevious?.let {
                                    CyberChip(String.format(Locale.getDefault(), "%.0f km rodados", it), CyberPink)
                                }
                                stat?.cycleKmL?.let {
                                    CyberChip(String.format(Locale.getDefault(), "%.1f km/L", it), CyberGreen)
                                }
                                stat?.cycleCostPerKm?.let {
                                    CyberChip(String.format(Locale.getDefault(), "R$ %.2f/km", it), CyberAcid)
                                }
                            }
                            sinceNow?.let {
                                Text(
                                    text = String.format(Locale.getDefault(), "Rodados desde este abastecimento: %.0f km", it),
                                    color = CyberCyan,
                                    fontSize = 12.sp
                                )
                            }
                            if (stat?.kmSincePrevious != null && stat.cycleKmL == null && !entry.isFullTank) {
                                Text("Parcial: a média sai no próximo tanque cheio.", color = TextTertiary, fontSize = 11.sp)
                            }
                        }

                        // Map Location Row (View on Map if set, or Add Location Later if not set!)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (hasLoc) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.LocationOn,
                                        contentDescription = null,
                                        tint = CyberCyan,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = "Local Salvo no Mapa",
                                        color = CyberCyan,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                }

                                FilledTonalButton(
                                    onClick = { editingLocationEntry = entry },
                                    shape = RectangleShape,
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                    colors = ButtonDefaults.filledTonalButtonColors(
                                        containerColor = CyberPanelRaised,
                                        contentColor = CyberAcid
                                    ),
                                    modifier = Modifier.height(34.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Map,
                                        contentDescription = null,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "Ver no Mapa",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            } else {
                                Text(
                                    text = "Sem local definido",
                                    color = TextTertiary,
                                    fontSize = 12.sp,
                                    modifier = Modifier.weight(1f)
                                )

                                Button(
                                    onClick = { editingLocationEntry = entry },
                                    shape = RectangleShape,
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = CyberOrange.copy(alpha = 0.2f),
                                        contentColor = CyberOrange
                                    ),
                                    modifier = Modifier.height(34.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.EditLocationAlt,
                                        contentDescription = null,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "Marcar Local no Mapa",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}


@Composable
fun EditFuelEntryDialog(
    entry: FuelItem,
    onConfirm: (
        station: String,
        liters: Double,
        price: Double,
        total: Double,
        odo: Double,
        notes: String,
        isFull: Boolean,
        fuelType: String
    ) -> Unit,
    onDismiss: () -> Unit
) {
    var station by remember { mutableStateOf(entry.stationName) }
    var litersStr by remember { mutableStateOf(String.format(Locale.US, "%.1f", entry.liters)) }
    var priceStr by remember { mutableStateOf(String.format(Locale.US, "%.2f", entry.pricePerLiter)) }
    var odoStr by remember { mutableStateOf(if (entry.odometerKm > 0) String.format(Locale.US, "%.0f", entry.odometerKm) else "") }
    var notes by remember { mutableStateOf(entry.notes) }
    var isFullTank by remember { mutableStateOf(entry.isFullTank) }
    var chosenFuelType by remember { mutableStateOf(entry.fuelType) }

    val commonStations = listOf("Posto Shell", "Posto Ipiranga", "Posto BR Petrobras", "Posto Ale")
    val fuelTypes = listOf("Gasolina Comum", "Gasolina Aditivada", "Etanol", "Diesel S10", "GNV")

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(RectangleShape)
                        .background(CyberMagenta.copy(alpha = 0.2f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Edit,
                        contentDescription = null,
                        tint = CyberAcid,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Text("Editar Abastecimento", fontWeight = FontWeight.Bold, color = TextPrimary, fontSize = 18.sp)
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedTextField(
                    value = station,
                    onValueChange = { station = it },
                    label = { Text("Nome do Posto") },
                    placeholder = { Text("Ex: Posto Shell Jardins") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(commonStations) { s ->
                        SuggestionChip(
                            onClick = { station = s },
                            label = { Text(s, fontSize = 11.sp) }
                        )
                    }
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = litersStr,
                        onValueChange = { litersStr = it },
                        label = { Text("Litros (L)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = priceStr,
                        onValueChange = { priceStr = it },
                        label = { Text("Preço / Litro") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }

                OutlinedTextField(
                    value = odoStr,
                    onValueChange = { odoStr = it },
                    label = { Text("Odômetro (km)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Text("Tipo de Combustível:", color = TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(fuelTypes) { fType ->
                        FilterChip(
                            selected = fType == chosenFuelType,
                            onClick = { chosenFuelType = fType },
                            label = { Text(fType, fontSize = 11.sp) }
                        )
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RectangleShape)
                        .background(CyberPanelRaised)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text("Tanque Cheio?", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        Text(if (isFullTank) "🟢 Sim (Calcula média km/L)" else "🟡 Abastecimento parcial", color = TextSecondary, fontSize = 11.sp)
                    }
                    Switch(
                        checked = isFullTank,
                        onCheckedChange = { isFullTank = it }
                    )
                }

                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it },
                    label = { Text("Observações") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                shape = RectangleShape,
                onClick = {
                    val l = litersStr.replace(',', '.').toDoubleOrNull() ?: entry.liters
                    val p = priceStr.replace(',', '.').toDoubleOrNull() ?: entry.pricePerLiter
                    val o = odoStr.replace(',', '.').toDoubleOrNull() ?: entry.odometerKm
                    val tot = l * p
                    onConfirm(
                        if (station.isBlank()) entry.stationName else station.trim(),
                        l, p, tot, o, notes.trim(), isFullTank, chosenFuelType
                    )
                },
                colors = ButtonDefaults.buttonColors(containerColor = CyberMagenta)
            ) {
                Text("Salvar Alterações", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(shape = RectangleShape, onClick = onDismiss) {
                Text("Cancelar", color = TextSecondary)
            }
        },
        containerColor = CyberPanelRaised
    )
}
