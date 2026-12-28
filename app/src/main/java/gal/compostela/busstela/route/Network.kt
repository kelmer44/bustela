package gal.compostela.busstela.route

import java.time.LocalDate

class NetworkStop(val id: String, val place: Place)
class Route(val line: String, val color: String, val textColor: String)

/** One bus run. Times are seconds from midnight of the service day and may pass 24 h. */
class Trip(
    val route: Route, val headsign: String, val service: String, val stops: IntArray, val arrivals: IntArray, val departures: IntArray,
    val shape: Shape? = null, val stopDistances: DoubleArray? = null,
    /** STELA's code for the line's direction, which buses report too. */
    val shapeId: String = "",
)

/** The road a bus follows: points and how far along each one is. */
class Shape(val points: List<Place>, val distances: DoubleArray) {
    fun between(from: Double, to: Double) = points.filterIndexed { i, _ -> distances[i] > from && distances[i] < to }
}

class Service(val weekdays: List<Boolean>, val first: LocalDate, val last: LocalDate, val added: Set<LocalDate>, val removed: Set<LocalDate>) {
    fun runsOn(date: LocalDate) = date in added ||
        (date !in removed && date >= first && date <= last && weekdays[date.dayOfWeek.value - 1])
}

/** A walk between two stops, in seconds. */
class Transfer(val to: Int, val seconds: Int)

class Network(val stops: List<NetworkStop>, val trips: List<Trip>, val services: Map<String, Service>, val transfers: List<List<Transfer>>)

/** Changes on foot between stops close enough to walk. */
fun transfers(stops: List<NetworkStop>): List<List<Transfer>> = stops.indices.map { a ->
    stops.indices.filter { it != a }.mapNotNull { b ->
        val metres = metres(stops[a].place, stops[b].place)
        if (metres <= 250) Transfer(b, walkSeconds(metres)) else null
    }
}
