package gal.compostela.busstela.route

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.LocalDateTime
import kotlin.math.cos
import kotlin.math.hypot

/** Straight-line distance in metres; accurate enough at city scale. */
fun metres(a: Place, b: Place): Double =
    hypot((a.lat - b.lat) * 111_320, (a.lon - b.lon) * 111_320 * cos(Math.toRadians(a.lat)))

/** Walking time at 4.5 km/h, with 30 % added because streets are not straight. */
fun walkSeconds(metres: Double) = (metres * 1.3 / 1.25).toInt()

private const val MAX_RIDES = 4
private const val CHANGE = 120          // spare seconds needed to catch the next bus
private const val ACCESS_METRES = 800.0 // to the first stop and from the last
private const val WALK_ONLY_METRES = 2000.0

/** Plans on the device from a timetable, with the RAPTOR algorithm: round n finds the best arrival using n buses. */
class LocalRoutePlanner(private val network: suspend () -> Network) : RoutePlanner {

    override suspend fun plan(from: Place, to: Place, departAt: LocalDateTime): List<Journey> {
        val net = network()
        return withContext(Dispatchers.Default) { Search(net, from, to, departAt.toLocalDate()).options(departAt) }
    }

    /** A trip on the searched date; [offset] is -86400 for one that began the day before. */
    private class Run(val trip: Trip, val offset: Int) {
        fun arrival(i: Int) = trip.arrivals[i] + offset
        fun departure(i: Int) = trip.departures[i] + offset
    }

    /** Runs calling at the same stops in the same order. */
    private class Pattern(val stops: IntArray, val runs: List<Run>)

    /** How a stop was reached: by walking from the origin, by bus, or by walking from another stop. */
    private class Label(val time: Int, val stop: Int, val previous: Label?, val run: Run? = null, val boarded: Int = 0, val alighted: Int = 0)

    private class Search(val net: Network, val from: Place, val to: Place, val date: LocalDate) {
        val patterns: List<Pattern> = listOf(date to 0, date.minusDays(1) to -86_400)
            .flatMap { (day, offset) ->
                net.trips.filter { net.services[it.service]?.runsOn(day) == true }
                    .map { Run(it, offset) }
                    .filter { it.arrival(it.trip.stops.lastIndex) >= 0 }
            }
            .groupBy { it.trip.stops.toList() }
            .map { (stops, runs) -> Pattern(stops.toIntArray(), runs.sortedBy { it.departure(0) }) }
        val calls: List<List<Pair<Pattern, Int>>> = List(net.stops.size) { ArrayList<Pair<Pattern, Int>>() }.also { at ->
            patterns.forEach { p -> p.stops.forEachIndexed { i, s -> at[s].add(p to i) } }
        }
        val access = nearby(from)
        val egress = nearby(to)

        private fun nearby(place: Place): Map<Int, Int> = net.stops.indices
            .map { it to metres(place, net.stops[it].place) }
            .filter { it.second <= ACCESS_METRES }
            .associate { it.first to walkSeconds(it.second) }

        fun options(departAt: LocalDateTime): List<Journey> {
            val found = ArrayList<Journey>()
            var after = departAt.toLocalTime().toSecondOfDay()
            // ask again just after each first bus, to offer later departures too
            repeat(4) {
                val batch = earliest(after)
                found += batch
                val next = batch.minOfOrNull { j -> seconds(j.legs.first { it is Leg.Bus }.start) - walkBefore(j) } ?: return@repeat
                after = next + 60
            }
            val useful = found.distinct().filter { j ->
                found.none { o ->
                    o != j && o.depart >= j.depart && o.arrive <= j.arrive && o.rides <= j.rides &&
                        (o.depart > j.depart || o.arrive < j.arrive || o.rides < j.rides)
                }
            }.toMutableList()
            val direct = metres(from, to)
            if (direct <= WALK_ONLY_METRES) {
                val walk = Journey(listOf(Leg.Walk(from, to, departAt, departAt.plusSeconds(walkSeconds(direct).toLong()))))
                useful.removeAll { it.arrive >= walk.arrive }
                useful.add(walk)
            }
            return useful.sortedWith(compareBy({ it.arrive }, { it.rides })).take(5)
        }

        private fun walkBefore(j: Journey) = (j.legs.first() as? Leg.Walk)?.let { seconds(it.end) - seconds(it.start) } ?: 0

        private fun seconds(time: LocalDateTime) = java.time.Duration.between(date.atStartOfDay(), time).seconds.toInt()

        /** For each number of buses, the journey arriving first, if it beats those with fewer. */
        private fun earliest(depart: Int): List<Journey> {
            val best = arrayOfNulls<Label>(net.stops.size)
            var marked = HashSet<Int>()
            access.forEach { (stop, walk) -> best[stop] = Label(depart + walk, stop, null); marked.add(stop) }
            val journeys = ArrayList<Journey>()
            var bestArrival = Int.MAX_VALUE
            for (round in 1..MAX_RIDES) {
                val before = best.copyOf()
                val start = HashMap<Pattern, Int>()
                for (s in marked) for ((pattern, i) in calls[s]) start.merge(pattern, i, ::minOf)
                val ridden = HashMap<Int, Label>()
                for ((pattern, first) in start) {
                    var run: Run? = null
                    var boardedAt = 0
                    var boardedFrom: Label? = null
                    for (i in first until pattern.stops.size) {
                        val s = pattern.stops[i]
                        val current = run
                        if (current != null && current.arrival(i) < (best[s]?.time ?: Int.MAX_VALUE)) {
                            val label = Label(current.arrival(i), s, boardedFrom, current, boardedAt, i)
                            best[s] = label
                            ridden[s] = label
                        }
                        val here = before[s] ?: continue
                        val ready = here.time + if (round > 1) CHANGE else 0
                        val catchable = pattern.runs.filter { it.departure(i) >= ready }.minByOrNull { it.departure(i) } ?: continue
                        if (current == null || catchable.departure(i) < current.departure(i)) {
                            run = catchable
                            boardedAt = i
                            boardedFrom = here
                        }
                    }
                }
                marked = HashSet(ridden.keys)
                for ((s, label) in ridden) for (t in net.transfers[s]) {
                    val time = label.time + t.seconds
                    if (time < (best[t.to]?.time ?: Int.MAX_VALUE)) {
                        best[t.to] = Label(time, t.to, label)
                        marked.add(t.to)
                    }
                }
                val end = egress.entries.mapNotNull { (s, walk) -> best[s]?.let { it to it.time + walk } }.minByOrNull { it.second }
                // another change has to save at least two minutes to be worth offering
                if (end != null && end.first.hasRide() && end.second <= bestArrival - if (journeys.isEmpty()) 0 else 120) {
                    bestArrival = end.second
                    journeys.add(journey(end.first, end.second))
                }
                if (marked.isEmpty()) break
            }
            return journeys
        }

        /** Follows the road where the timetable has its shape, else goes from stop to stop. */
        private fun path(trip: Trip, board: Int, alight: Int): List<Place> {
            val distances = trip.stopDistances
            val road = if (distances == null) emptyList() else trip.shape?.between(distances[board], distances[alight]).orEmpty()
            val first = net.stops[trip.stops[board]].place
            val last = net.stops[trip.stops[alight]].place
            return if (road.isNotEmpty()) listOf(first) + road + last else (board..alight).map { net.stops[trip.stops[it]].place }
        }

        private fun Label.hasRide(): Boolean = run != null || previous?.hasRide() == true

        private fun at(seconds: Int) = date.atStartOfDay().plusSeconds(seconds.toLong())

        private fun journey(last: Label, arrival: Int): Journey {
            val chain = generateSequence(last) { it.previous }.toList().asReversed()
            val legs = ArrayList<Leg>()
            for ((i, label) in chain.withIndex()) {
                val run = label.run
                val here = net.stops[label.stop].place
                if (run != null) {
                    val board = net.stops[run.trip.stops[label.boarded]].place
                    legs.add(Leg.Bus(run.trip.route.line, run.trip.route.color, run.trip.route.textColor, run.trip.headsign,
                        label.alighted - label.boarded, board, here, at(run.departure(label.boarded)), at(run.arrival(label.alighted)),
                        path(run.trip, label.boarded, label.alighted)))
                } else if (i > 0) {
                    val previous = chain[i - 1]
                    legs.add(Leg.Walk(net.stops[previous.stop].place, here, at(previous.time), at(label.time)))
                }
            }
            // leave as late as still catches the first bus
            val boarding = legs.first().start
            val toStop = access.getValue(chain.first().stop).toLong()
            if (toStop > 0) legs.add(0, Leg.Walk(from, legs.first().from, boarding.minusSeconds(toStop), boarding))
            val fromStop = arrival - last.time
            if (fromStop > 0) legs.add(Leg.Walk(legs.last().to, to, at(last.time), at(arrival)))
            return Journey(legs)
        }
    }
}
