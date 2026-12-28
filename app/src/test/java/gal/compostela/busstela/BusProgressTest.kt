package gal.compostela.busstela

import gal.compostela.busstela.route.*
import org.junit.Assert.assertEquals
import org.junit.Test

class BusProgressTest {
    // a road going north and back down the same way
    private val places = listOf(42.880, 42.885, 42.890, 42.885, 42.880).map { Place("", it, -8.54) }
    private val stops = places.mapIndexed { i, p -> NetworkStop("$i", p) }
    private val distances = doubleArrayOf(0.0, 556.0, 1113.0, 1669.0, 2226.0)
    private val network = Network(stops, listOf(Trip(Route("A", "#000000", "#FFFFFF"), "End", "s", intArrayOf(0, 1, 2, 3, 4),
        IntArray(5), IntArray(5), Shape(places, distances), distances, "010001")), emptyMap(), emptyList())

    private fun next(lat: Double, heading: Int) =
        progress(network, Vehicle("1", "1", lat, -8.54, "", "", "010001", heading, 20))!!.next.map { it.id }

    @Test fun listsOnlyTheStopsAhead() = assertEquals(listOf("1", "2", "3", "4"), next(42.882, 0))

    @Test fun aStopWaitingForTheFollowingBusHasBeenPassed() {
        val minutes = mapOf("a" to 30, "b" to 0, "d" to 4)
        assertEquals(listOf("b", "c", "d"), stillAhead(listOf("a", "b", "c", "d")) { minutes[it] })
    }

    @Test fun usesTheHeadingWhereTheRoadIsUsedBothWays() = assertEquals(listOf("4"), next(42.882, 180))
}
