package de.dennisguse.opentracks.util

import de.dennisguse.opentracks.ui.model.FuelItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FuelPerFillTest {

    private fun fill(id: Long, odo: Double, liters: Double, full: Boolean = true, total: Double = liters * 6.0) =
        FuelItem(id, dateTime = id * 1000, stationName = "Posto", liters = liters, pricePerLiter = 6.0,
            totalCost = total, odometerKm = odo, notes = "", isFullTank = full)

    @Test
    fun kmSincePreviousAndFullToFullCycles() {
        val stats = FuelEfficiencyCalculator.perFill(listOf(
            fill(1, 10_000.0, 40.0),
            fill(2, 10_200.0, 15.0, full = false),
            fill(3, 10_480.0, 25.0),
            fill(4, 10_900.0, 35.0)
        ))
        assertNull(stats[1]!!.kmSincePrevious)
        assertNull(stats[1]!!.cycleKmL)

        // partial: distance yes, average waits for the next full tank
        assertEquals(200.0, stats[2]!!.kmSincePrevious!!, 1e-9)
        assertNull(stats[2]!!.cycleKmL)

        // full after a partial: 480 km over the 15 + 25 L put in since the last full tank
        assertEquals(280.0, stats[3]!!.kmSincePrevious!!, 1e-9)
        assertEquals(12.0, stats[3]!!.cycleKmL!!, 1e-9)
        assertEquals(240.0 / 480.0, stats[3]!!.cycleCostPerKm!!, 1e-9)

        assertEquals(12.0, stats[4]!!.cycleKmL!!, 1e-9)
        assertEquals((200.0 + 280.0 + 420.0) / 3, FuelEfficiencyCalculator.averageKmPerFill(stats)!!, 1e-9)
    }

    @Test
    fun fillsWithoutOdometerAreLeftOut() {
        val stats = FuelEfficiencyCalculator.perFill(listOf(fill(1, 0.0, 30.0), fill(2, 500.0, 30.0)))
        assertNull(stats[1])
        assertNull(stats[2]!!.kmSincePrevious)
        assertNull(FuelEfficiencyCalculator.averageKmPerFill(stats))
    }
}
