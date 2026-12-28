package gal.compostela.busstela.route

import java.time.Duration
import java.time.LocalDateTime

/*
 * The only route planning types the UI knows. To plan some other way (a web service, say), implement
 * [RoutePlanner] and change the one line in MainActivity that creates it.
 */

data class Place(val name: String, val lat: Double, val lon: Double)

sealed interface Leg {
    val from: Place
    val to: Place
    val start: LocalDateTime
    val end: LocalDateTime
    /** The line to draw on a map; only its coordinates matter. */
    val path: List<Place> get() = listOf(from, to)
    val minutes: Int get() = ((Duration.between(start, end).seconds + 59) / 60).toInt()

    data class Walk(
        override val from: Place, override val to: Place,
        override val start: LocalDateTime, override val end: LocalDateTime,
    ) : Leg

    data class Bus(
        val line: String, val color: String, val textColor: String, val headsign: String, val stops: Int,
        override val from: Place, override val to: Place,
        override val start: LocalDateTime, override val end: LocalDateTime,
        override val path: List<Place> = listOf(from, to),
    ) : Leg
}

data class Journey(val legs: List<Leg>) {
    val depart get() = legs.first().start
    val arrive get() = legs.last().end
    val rides get() = legs.count { it is Leg.Bus }
}

interface RoutePlanner {
    /** Journeys leaving at or after [departAt], ordered by arrival. Empty if there is no reasonable one. */
    suspend fun plan(from: Place, to: Place, departAt: LocalDateTime): List<Journey>
}
