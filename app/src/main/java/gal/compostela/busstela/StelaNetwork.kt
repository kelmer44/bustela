package gal.compostela.busstela

import gal.compostela.busstela.route.*
import java.time.LocalDate

/**
 * One direction of a line: the road and stops of one of its departures, and when departures leave on each date. All
 * departures of a direction are taken to call at the same stops with the same running times.
 */
class LineDirection(val line: Line, val code: String, val name: String, val path: List<Point>, val starts: Map<LocalDate, List<String>>)

private fun seconds(time: String) = time.split(":").let { it[0].trim().toInt() * 3600 + it[1].trim().toInt() * 60 }

fun buildNetwork(stops: List<Stop>, directions: List<LineDirection>): Network {
    val all = stops.map { NetworkStop(it.code, Place(it.name, it.lat, it.lon)) }.toMutableList()
    val index = all.withIndex().associate { it.value.id to it.index }.toMutableMap()
    val trips = ArrayList<Trip>()
    for (direction in directions) {
        val points = direction.path
        val places = points.map { Place("", it.lat, it.lon) }
        val distances = DoubleArray(places.size)
        for (i in 1 until places.size) distances[i] = distances[i - 1] + metres(places[i - 1], places[i])
        val calls = points.indices.filter { points[it].stop != null }
        val timed = calls.filter { points[it].time.isNotBlank() }
        if (calls.size < 2 || timed.isEmpty()) continue
        val start = seconds(points[timed.first()].time)
        fun elapsed(i: Int) = (seconds(points[i].time) - start + 86_400) % 86_400
        // the service leaves a few stops untimed: place them by distance between their neighbours
        val offsets = IntArray(calls.size) { n ->
            val i = calls[n]
            val before = timed.lastOrNull { it <= i } ?: timed.first()
            val after = timed.firstOrNull { it >= i } ?: timed.last()
            if (before == after || distances[after] == distances[before]) elapsed(before)
            else elapsed(before) + ((elapsed(after) - elapsed(before)) * (distances[i] - distances[before]) /
                (distances[after] - distances[before])).toInt()
        }
        val visited = IntArray(calls.size) { n ->
            val point = points[calls[n]]
            index.getOrPut(point.stop!!) {
                all.add(NetworkStop(point.stop, Place(point.stopName, point.lat, point.lon)))
                all.lastIndex
            }
        }
        val route = Route(direction.line.number, direction.line.color, direction.line.textColor)
        val shape = Shape(places, distances)
        val along = DoubleArray(calls.size) { distances[calls[it]] }
        for ((date, times) in direction.starts) for (time in times) {
            val at = IntArray(offsets.size) { seconds(time) + offsets[it] }
            trips.add(Trip(route, direction.name.substringAfterLast(" - "), date.toString(), visited, at, at, shape, along, direction.code))
        }
    }
    // each date is a service of its own, running that day only
    val services = directions.flatMap { it.starts.keys }.distinct().associate {
        it.toString() to Service(List(7) { false }, it, it, setOf(it), emptySet())
    }
    return Network(all, trips, services, transfers(all))
}
