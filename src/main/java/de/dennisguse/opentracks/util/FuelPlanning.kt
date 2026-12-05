package de.dennisguse.opentracks.util

import de.dennisguse.opentracks.ui.model.FuelItem
import de.dennisguse.opentracks.ui.model.TripItem
import java.time.Instant
import java.time.ZoneId

/** Ethanol or gasoline, with the car's own km/L instead of the generic 70 % rule. */
object FuelChoice {

    data class Ratio(
        val gasolineKmL: Double,
        val ethanolKmL: Double,
        /** Each value measured at the pump (true) or the manual / default one (false). */
        val gasolineMeasured: Boolean,
        val ethanolMeasured: Boolean
    ) {
        /** Ethanol km/L as a share of gasoline km/L (0.70 = the usual rule). */
        val ratio: Double get() = if (gasolineKmL > 0) ethanolKmL / gasolineKmL else 0.7
        val isMeasured: Boolean get() = gasolineMeasured && ethanolMeasured
    }

    /** Ethanol yields about 70 % of gasoline per liter in flex engines (Etios 1.3 Inmetro: 8.8 / 12.6). */
    const val DEFAULT_RATIO = 0.70

    /**
     * The car's own ratio once both fuels have full-to-full pump cycles (even if trip estimates use
     * the manual values); before that the manual km/L would decide the answer, so use [DEFAULT_RATIO].
     */
    fun ratio(model: FuelConsumptionModel): Ratio {
        val gas = model.pump[FuelFamily.GASOLINA]
        val eth = model.pump[FuelFamily.ETANOL]
        if (gas != null && eth != null) return Ratio(gas.kmL, eth.kmL, gasolineMeasured = true, ethanolMeasured = true)
        val gasKmL = gas?.kmL ?: model.baseKmL(FuelFamily.GASOLINA)
        return Ratio(gasKmL, gasKmL * DEFAULT_RATIO, gasolineMeasured = gas != null, ethanolMeasured = false)
    }

    /** Highest ethanol price that still costs less per km than gasoline at [gasolinePrice]. */
    fun ethanolBreakEven(gasolinePrice: Double, r: Ratio) = gasolinePrice * r.ratio

    /** Highest gasoline price that still costs less per km than ethanol at [ethanolPrice]. */
    fun gasolineBreakEven(ethanolPrice: Double, r: Ratio) = if (r.ratio > 0) ethanolPrice / r.ratio else 0.0

    data class Verdict(val gasolinePerKm: Double, val ethanolPerKm: Double) {
        val cheaper: FuelFamily get() = if (ethanolPerKm < gasolinePerKm) FuelFamily.ETANOL else FuelFamily.GASOLINA
        /** How much the cheaper one saves per 100 km. */
        val savingPer100Km: Double get() = kotlin.math.abs(gasolinePerKm - ethanolPerKm) * 100
    }

    fun compare(gasolinePrice: Double, ethanolPrice: Double, r: Ratio): Verdict? {
        if (gasolinePrice <= 0 || ethanolPrice <= 0 || r.gasolineKmL <= 0 || r.ethanolKmL <= 0) return null
        return Verdict(gasolinePrice / r.gasolineKmL, ethanolPrice / r.ethanolKmL)
    }

    /** Last price paid for [family], or null if never filled with it. */
    fun lastPrice(fills: List<FuelItem>, family: FuelFamily): Double? =
        fills.filter { FuelFamily.of(it.fuelType) == family && it.pricePerLiter > 0 }.maxByOrNull { it.dateTime }?.pricePerLiter
}

/** When the tank reaches the reserve at the usual daily mileage. */
object RefuelForecast {

    data class Forecast(
        /** km until the reserve. */
        val kmToReserve: Double,
        val kmPerDay: Double,
        /** Days until the reserve; null when there is no recent driving to project. */
        val days: Double?,
        /** Day the reserve is reached (start of day, epoch ms); null like [days]. */
        val dateMs: Long?
    ) {
        val refuelNow: Boolean get() = kmToReserve <= 0
    }

    /**
     * [reserveFraction] of the tank is kept as reserve. Daily mileage is the average over the
     * last [windowDays] (or since the first trip, at least a week, when the history is shorter).
     */
    fun forecast(
        trips: List<TripItem>,
        nowMs: Long,
        zone: ZoneId,
        litersNow: Double,
        kmL: Double,
        tankLiters: Double,
        reserveFraction: Double = 0.15,
        windowDays: Int = 28
    ): Forecast {
        val kmToReserve = (litersNow - tankLiters * reserveFraction) * kmL
        val windowStart = nowMs - windowDays * DAY_MS
        val recent = trips.filter { it.startTimeMs in windowStart..nowMs }
        val first = trips.minOfOrNull { it.startTimeMs }
        val spanDays = if (first == null) windowDays.toDouble()
            else ((nowMs - maxOf(first, windowStart)) / DAY_MS.toDouble()).coerceIn(7.0, windowDays.toDouble())
        val kmPerDay = recent.sumOf { it.distanceKm } / spanDays
        if (kmPerDay < 0.5) return Forecast(kmToReserve, kmPerDay, null, null)
        val days = (kmToReserve / kmPerDay).coerceAtLeast(0.0)
        val date = Instant.ofEpochMilli(nowMs + (days * DAY_MS).toLong()).atZone(zone).toLocalDate()
        return Forecast(kmToReserve, kmPerDay, days, date.atStartOfDay(zone).toInstant().toEpochMilli())
    }

    fun daysUntil(dateMs: Long, nowMs: Long, zone: ZoneId): Long =
        java.time.temporal.ChronoUnit.DAYS.between(
            Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate(),
            Instant.ofEpochMilli(dateMs).atZone(zone).toLocalDate()
        )

    private const val DAY_MS = 86_400_000L
}

/**
 * Trip fuel adjusted to the pump. Between two full tanks the pump says how many liters the car
 * really burned; the trips of that stretch keep their relative estimates (traffic, speed) but are
 * scaled so their average km/L equals the pump's, and their cost uses what was actually paid.
 * Trips after the last full tank keep the estimate.
 */
object PumpReconciliation {

    fun apply(trips: List<TripItem>, fills: List<FuelItem>): List<TripItem> {
        val sorted = fills.filter { it.odometerKm > 0 }.sortedWith(compareBy({ it.odometerKm }, { it.dateTime }))
        val fulls = sorted.indices.filter { sorted[it].isFullTank }
        if (fulls.size < 2) return trips
        val adjusted = mutableMapOf<Long, TripItem>()
        for (k in 1 until fulls.size) {
            val a = fulls[k - 1]
            val b = fulls[k]
            val openMs = sorted[a].dateTime
            val closeMs = sorted[b].dateTime
            if (closeMs <= openMs) continue
            val km = sorted[b].odometerKm - sorted[a].odometerKm
            val refill = (a + 1..b).sumOf { sorted[it].liters }
            val pumpKmL = if (refill > 0) km / refill else 0.0
            if (km <= 0 || pumpKmL !in 3.0..35.0) continue
            // the fuel burned is the one put in at the opening fills
            val opening = (a until b).map { sorted[it] }
            val paidLiters = opening.sumOf { it.liters }
            val pricePerLiter = if (paidLiters > 0) opening.sumOf { it.totalCost } / paidLiters else 0.0

            val inCycle = trips.filter { it.startTimeMs in openMs until closeMs && it.distanceKm > 0 && it.fuelLiters > 0 }
            val tripKm = inCycle.sumOf { it.distanceKm }
            val tripLiters = inCycle.sumOf { it.fuelLiters }
            if (tripKm <= 0 || tripLiters <= 0) continue
            val factor = (tripKm / tripLiters) / pumpKmL
            if (factor !in 0.5..2.0) continue  // odometer typo or a wrong fill: keep the estimate
            for (t in inCycle) {
                val liters = t.fuelLiters * factor
                adjusted[t.id] = t.copy(
                    fuelLiters = liters,
                    kmL = t.distanceKm / liters,
                    fuelCost = if (pricePerLiter > 0) liters * pricePerLiter else t.fuelCost * factor,
                    fuelFromPump = true
                )
            }
        }
        return if (adjusted.isEmpty()) trips else trips.map { adjusted[it.id] ?: it }
    }
}
