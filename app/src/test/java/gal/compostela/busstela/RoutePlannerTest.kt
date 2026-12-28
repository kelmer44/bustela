package gal.compostela.busstela

import gal.compostela.busstela.route.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

class RoutePlannerTest {
    // four stops about 2 km apart, so none can be reached from another on foot
    private val stops = (0..3).map { NetworkStop("$it", Place("S$it", 42.80 + it * 0.02, -8.54)) }
    private val always = Service(List(7) { true }, LocalDate.of(2026, 1, 1), LocalDate.of(2027, 1, 1), emptySet(), emptySet())

    private fun trip(line: String, vararg calls: Pair<Int, Int>) = Trip(Route(line, "#000000", "#FFFFFF"), line, "s",
        IntArray(calls.size) { calls[it].first }, IntArray(calls.size) { calls[it].second * 60 }, IntArray(calls.size) { calls[it].second * 60 })

    private fun plan(vararg trips: Trip, departAt: String = "2026-03-02T08:00") = runBlocking {
        val network = Network(stops, trips.toList(), mapOf("s" to always), List(stops.size) { emptyList() })
        LocalRoutePlanner { network }.plan(stops[0].place, stops[3].place, LocalDateTime.parse(departAt))
    }

    @Test fun changesBusWhenNoneGoesThrough() {
        val journey = plan(trip("A", 0 to 490, 1 to 500), trip("B", 1 to 505, 3 to 520)).single()
        assertEquals(listOf("A", "B"), journey.legs.map { (it as Leg.Bus).line })
        assertEquals("2026-03-02T08:40", journey.arrive.toString())
    }

    @Test fun aBusLegFollowsTheShapeBetweenItsStops() {
        val bend = Place("", 42.83, -8.50)
        val shape = Shape(listOf(stops[0].place, bend, stops[3].place), doubleArrayOf(0.0, 50.0, 100.0))
        val trip = Trip(Route("A", "#000000", "#FFFFFF"), "A", "s", intArrayOf(0, 3), intArrayOf(490 * 60, 500 * 60),
            intArrayOf(490 * 60, 500 * 60), shape, doubleArrayOf(0.0, 100.0))
        assertEquals(listOf(stops[0].place, bend, stops[3].place), plan(trip).single().legs.single().path)
    }

    @Test fun doesNotOfferAChangeThereIsNoTimeFor() {
        assertTrue(plan(trip("A", 0 to 490, 1 to 500), trip("B", 1 to 501, 3 to 520)).isEmpty())
    }

    @Test fun findsABusThatRunsPastMidnight() {
        // 24:30 on the previous service day is 00:30 today
        val journey = plan(trip("N", 0 to 1470, 3 to 1490), departAt = "2026-03-02T00:10").first()
        assertEquals("2026-03-02T00:30", journey.depart.toString())
    }
}
