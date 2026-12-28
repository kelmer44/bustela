package gal.compostela.busstela

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class StelaNetworkTest {
    private val date = LocalDate.of(2026, 3, 2)
    private fun point(lat: Double, stop: String?, time: String = "") = Point(lat, -8.54, stop, stop.orEmpty(), time)

    @Test fun everyDepartureGetsTheRunningTimesOfThePathAndUntimedStopsAreFilledIn() {
        val path = listOf(point(42.80, "a", "07:00"), point(42.81, "b"), point(42.815, null), point(42.82, "c", "07:10"))
        val line = Line("1", "1", "One", "#000000", "#FFFFFF")
        val network = buildNetwork(emptyList(), listOf(LineDirection(line, "010001", "Here - There", path, mapOf(date to listOf("15:30", "23:55")))))
        assertArrayEquals(intArrayOf(55800, 56100, 56400), network.trips[0].arrivals)
        assertEquals(86400, network.trips[1].arrivals[1])
        assertEquals("There", network.trips[0].headsign)
        assertEquals(true, network.services.getValue(network.trips[0].service).runsOn(date))
        assertEquals(false, network.services.getValue(network.trips[0].service).runsOn(date.plusDays(1)))
    }

    @Test fun warnsAroundHolidays() {
        assertEquals(LocalDate.of(2027, 3, 28), easter(2027))
        assertEquals(HolidayPeriod.CHRISTMAS, holidayPeriod(LocalDate.of(2026, 12, 28)))
        assertEquals(HolidayPeriod.EASTER, holidayPeriod(LocalDate.of(2027, 3, 26)))
        assertEquals(HolidayPeriod.HOLIDAY, holidayPeriod(LocalDate.of(2027, 7, 24)))
        assertNull(holidayPeriod(LocalDate.of(2027, 2, 10)))
    }
}
