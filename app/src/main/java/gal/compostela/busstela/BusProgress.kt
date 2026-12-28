package gal.compostela.busstela

import gal.compostela.busstela.route.Network
import gal.compostela.busstela.route.NetworkStop
import gal.compostela.busstela.route.Place
import gal.compostela.busstela.route.Shape
import gal.compostela.busstela.route.metres
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos

/** Where a bus is going, and the stops it has still to call at, nearest first. */
class Progress(val headsign: String, val next: List<NetworkStop>)

/** Null if the timetable does not know the bus's direction. */
fun progress(network: Network, bus: Vehicle): Progress? {
    val trip = network.trips.filter { it.shapeId == bus.direction }.maxByOrNull { it.stops.size } ?: return null
    val shape = trip.shape ?: return null
    val distances = trip.stopDistances ?: return null
    val travelled = along(shape, Place("", bus.lat, bus.lon), bus.heading.takeIf { bus.speed > 0 })
    // a few metres of grace: a bus standing at a stop has not left it
    return Progress(trip.headsign, trip.stops.indices.filter { distances[it] > travelled - 25 }.map { network.stops[trip.stops[it]] })
}

/**
 * Drops leading stops the bus has in fact left: times must grow along the way, so a stop whose next bus is later than at a
 * stop further on is waiting for the following bus.
 */
fun <T> stillAhead(stops: List<T>, minutes: (T) -> Int?): List<T> = stops.drop(stops.indices.indexOfLast { i ->
    val here = minutes(stops[i])
    here != null && stops.drop(i + 1).any { later -> minutes(later)?.let { it < here } == true }
} + 1)

/** How far along [shape] the point nearest to [at] is, preferring road that runs the way the bus is heading. */
private fun along(shape: Shape, at: Place, heading: Int?): Double {
    var best = 0.0
    var bestScore = Double.MAX_VALUE
    for (i in 0 until shape.points.size - 1) {
        val a = shape.points[i]
        val b = shape.points[i + 1]
        val scale = cos(Math.toRadians(a.lat))
        val dx = (b.lon - a.lon) * scale
        val dy = b.lat - a.lat
        val length = dx * dx + dy * dy
        val t = if (length == 0.0) 0.0 else (((at.lon - a.lon) * scale * dx + (at.lat - a.lat) * dy) / length).coerceIn(0.0, 1.0)
        val nearest = Place("", a.lat + t * (b.lat - a.lat), a.lon + t * (b.lon - a.lon))
        // streets used both ways, and loops, pass the same place twice
        val wrongWay = heading != null && length > 0 &&
            abs((Math.toDegrees(atan2(dx, dy)) - heading + 540) % 360 - 180) > 90
        val score = metres(at, nearest) + if (wrongWay) 100 else 0
        if (score < bestScore) {
            bestScore = score
            best = shape.distances[i] + t * (shape.distances[i + 1] - shape.distances[i])
        }
    }
    return best
}
