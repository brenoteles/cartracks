package de.dennisguse.opentracks.util

import de.dennisguse.opentracks.ui.model.FuelItem
import de.dennisguse.opentracks.ui.model.TripItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class FuelPlanningTest {
    private val zone = ZoneId.of("America/Sao_Paulo")
    private val day = 86_400_000L
    private fun ms(y: Int, m: Int, d: Int, h: Int = 12) = LocalDate.of(y, m, d).atTime(h, 0).atZone(zone).toInstant().toEpochMilli()

    private fun trip(id: Long, start: Long, km: Double, liters: Double, cost: Double = liters * 6.0) =
        TripItem(id, "", "", km, 30, start, "", 40.0, 80.0, liters, cost, kmL = km / liters)

    private fun fill(id: Long, at: Long, odo: Double, liters: Double, full: Boolean = true, price: Double = 6.0, type: String = "Gasolina Comum") =
        FuelItem(id, at, "Posto", liters, price, liters * price, odo, "", full, type)

    private fun model(manual: Map<FuelFamily, Double>, fills: List<FuelItem> = emptyList()) =
        FuelConsumptionModel(manual, true, FuelConsumptionModel.measureAtPump(fills), fills, "Gasolina Comum")

    @Test
    fun ethanolPaysOffOnlyBelowTheCarsOwnRatio() {
        // manual values do not decide (9 of 10 would make ethanol look great): 70 % until both are measured
        val manual = FuelChoice.ratio(model(mapOf(FuelFamily.GASOLINA to 10.0, FuelFamily.ETANOL to 9.0)))
        assertEquals(0.70, manual.ratio, 1e-9)
        val r = FuelChoice.ratio(model(mapOf(FuelFamily.GASOLINA to 13.0, FuelFamily.ETANOL to 5.0)))
        assertEquals(0.70, r.ratio, 1e-9)
        assertFalse(r.isMeasured)
        assertEquals(4.20, FuelChoice.ethanolBreakEven(6.0, r), 1e-9)
        assertEquals(6.0, FuelChoice.gasolineBreakEven(4.20, r), 1e-9)

        val v = FuelChoice.compare(gasolinePrice = 6.0, ethanolPrice = 4.0, r)!!
        assertEquals(FuelFamily.ETANOL, v.cheaper)
        // 6.0/13 = 0.4615 vs 4.0/9.1 = 0.4396 per km
        assertEquals((6.0 / 13 - 4.0 / 9.1) * 100, v.savingPer100Km, 1e-9)
        assertEquals(FuelFamily.GASOLINA, FuelChoice.compare(6.0, 4.5, r)!!.cheaper)
        assertNull(FuelChoice.compare(0.0, 4.5, r))
    }

    @Test
    fun ratioIsMeasuredOnceBothFuelsHaveFullTanks() {
        val day0 = ms(2026, 10, 1)
        val fills = listOf(
            fill(1, day0, 10_000.0, 40.0),
            fill(2, day0 + 10 * day, 10_520.0, 40.0, type = "Etanol"),        // gasoline: 520 / 40 = 13
            fill(3, day0 + 20 * day, 10_880.0, 40.0, type = "Etanol"),        // ethanol: 360 / 40 = 9
            fill(4, day0 + 30 * day, 11_240.0, 40.0)                           // ethanol: 360 / 40 = 9
        )
        val r = FuelChoice.ratio(model(mapOf(FuelFamily.GASOLINA to 10.0, FuelFamily.ETANOL to 9.0), fills))
        assertTrue(r.isMeasured)
        assertEquals(9.0 / 13.0, r.ratio, 1e-9)
    }

    @Test
    fun lastPriceIsPerFuel() {
        val fills = listOf(
            fill(1, ms(2026, 11, 1), 1000.0, 30.0, price = 6.10),
            fill(2, ms(2026, 11, 20), 1400.0, 30.0, price = 4.30, type = "Etanol"),
            fill(3, ms(2026, 12, 1), 1700.0, 30.0, price = 6.20, type = "Gasolina Aditivada")
        )
        assertEquals(6.20, FuelChoice.lastPrice(fills, FuelFamily.GASOLINA)!!, 1e-9)
        assertEquals(4.30, FuelChoice.lastPrice(fills, FuelFamily.ETANOL)!!, 1e-9)
        assertNull(FuelChoice.lastPrice(fills, FuelFamily.DIESEL))
    }

    @Test
    fun forecastUsesTheRecentDailyMileage() {
        val now = ms(2026, 12, 5)
        // 28 days, 40 km per day
        val trips = (1..28).map { trip(it.toLong(), now - it * day, 40.0, 3.0) }
        val f = RefuelForecast.forecast(trips, now, zone, litersNow = 30.0, kmL = 12.0, tankLiters = 45.0)
        // (30 - 6.75) L * 12 = 279 km to the reserve; 279 / 40 = 6.975 days
        assertEquals(279.0, f.kmToReserve, 1e-9)
        assertEquals(40.0, f.kmPerDay, 1e-9)
        assertEquals(6.975, f.days!!, 1e-9)
        // noon + 6.975 days is the 7th calendar day
        assertEquals(7, RefuelForecast.daysUntil(f.dateMs!!, now, zone))
        assertFalse(f.refuelNow)
    }

    @Test
    fun forecastWithoutRecentTripsHasNoDateAndBelowReserveAsksToRefuel() {
        val now = ms(2026, 12, 5)
        val none = RefuelForecast.forecast(emptyList(), now, zone, 30.0, 12.0, 45.0)
        assertNull(none.days)
        val low = RefuelForecast.forecast(listOf(trip(1, now - day, 50.0, 4.0)), now, zone, 5.0, 12.0, 45.0)
        assertTrue(low.refuelNow)
        assertEquals(0.0, low.days!!, 1e-9)
    }

    @Test
    fun tripsBetweenFullTanksMatchThePump() {
        val fills = listOf(
            fill(1, ms(2026, 11, 1, 8), 10_000.0, 40.0, price = 6.0),
            fill(2, ms(2026, 11, 10, 8), 10_300.0, 25.0, price = 6.5)   // 300 km / 25 L = 12 km/L
        )
        val trips = listOf(
            trip(10, ms(2026, 11, 2), 100.0, 10.0),   // estimated 10 km/L
            trip(11, ms(2026, 11, 5), 100.0, 5.0),    // estimated 20 km/L (road)
            trip(12, ms(2026, 11, 12), 50.0, 5.0)     // after the last full tank: untouched
        )
        val out = PumpReconciliation.apply(trips, fills).associateBy { it.id }
        // estimates average 200 km / 15 L = 13.33 km/L; the pump says 12 -> factor 1.111
        val factor = (200.0 / 15.0) / 12.0
        assertEquals(10.0 * factor, out[10]!!.fuelLiters, 1e-9)
        assertEquals(5.0 * factor, out[11]!!.fuelLiters, 1e-9)
        assertEquals(12.0, (200.0) / (out[10]!!.fuelLiters + out[11]!!.fuelLiters), 1e-9)
        // the fuel burned was the one bought at the opening fill (R$ 6,00/L)
        assertEquals(out[10]!!.fuelLiters * 6.0, out[10]!!.fuelCost, 1e-9)
        assertTrue(out[10]!!.fuelFromPump)
        assertFalse(out[12]!!.fuelFromPump)
        assertEquals(5.0, out[12]!!.fuelLiters, 1e-9)
    }

    @Test
    fun implausibleCyclesKeepTheEstimate() {
        val fills = listOf(
            fill(1, ms(2026, 11, 1, 8), 10_000.0, 40.0),
            fill(2, ms(2026, 11, 10, 8), 10_100.0, 40.0)   // 2.5 km/L: odometer typo
        )
        val trips = listOf(trip(10, ms(2026, 11, 2), 100.0, 10.0))
        assertEquals(trips, PumpReconciliation.apply(trips, fills))
    }
}
