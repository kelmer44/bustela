package gal.compostela.busstela.route

import java.io.InputStream
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.zip.ZipInputStream

class NetworkStop(val id: String, val place: Place)
class Route(val line: String, val color: String, val textColor: String)

/** One bus run. Times are seconds from midnight of the service day and may pass 24 h. */
class Trip(
    val route: Route, val headsign: String, val service: String, val stops: IntArray, val arrivals: IntArray, val departures: IntArray,
    val shape: Shape? = null, val stopDistances: DoubleArray? = null,
    /** The feed's id for the path; in this feed it is the STELA code of the line's direction. */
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

/** Reads a GTFS zip (https://gtfs.org). */
object Gtfs {
    fun read(input: InputStream): Network {
        val files = HashMap<String, List<Map<String, String>>>()
        val wanted = setOf("routes.txt", "stops.txt", "trips.txt", "stop_times.txt", "calendar.txt", "calendar_dates.txt", "transfers.txt", "shapes.txt")
        ZipInputStream(input).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.name in wanted) files[entry.name] = table(zip.readBytes().decodeToString().removePrefix("\uFEFF"))
            }
        }
        fun file(name: String) = files[name] ?: emptyList()

        val routes = file("routes.txt").associate {
            it.getValue("route_id") to Route(it["route_short_name"].orEmpty(),
                "#" + it["route_color"].orEmpty().ifEmpty { "1F5FA8" }, "#" + it["route_text_color"].orEmpty().ifEmpty { "FFFFFF" })
        }
        val stops = file("stops.txt").map {
            NetworkStop(it.getValue("stop_id"), Place(it.getValue("stop_name"), it.getValue("stop_lat").toDouble(), it.getValue("stop_lon").toDouble()))
        }
        val index = stops.withIndex().associate { it.value.id to it.index }
        val times = file("stop_times.txt").groupBy { it.getValue("trip_id") }
        val shapes = file("shapes.txt").groupBy { it.getValue("shape_id") }.mapValues { (_, rows) ->
            val sorted = rows.sortedBy { it.getValue("shape_pt_sequence").toInt() }
            Shape(sorted.map { Place("", it.getValue("shape_pt_lat").toDouble(), it.getValue("shape_pt_lon").toDouble()) },
                DoubleArray(sorted.size) { sorted[it]["shape_dist_traveled"]?.toDoubleOrNull() ?: 0.0 })
        }
        val trips = file("trips.txt").mapNotNull { t ->
            val rows = times[t.getValue("trip_id")]?.sortedBy { it.getValue("stop_sequence").toInt() } ?: return@mapNotNull null
            Trip(routes.getValue(t.getValue("route_id")), t["trip_headsign"].orEmpty(), t.getValue("service_id"),
                IntArray(rows.size) { index.getValue(rows[it].getValue("stop_id")) },
                IntArray(rows.size) { seconds(rows[it].getValue("arrival_time")) },
                IntArray(rows.size) { seconds(rows[it].getValue("departure_time")) },
                shapes[t["shape_id"]],
                rows.map { it["shape_dist_traveled"]?.toDoubleOrNull() }.takeIf { d -> d.none { it == null } }?.map { it!! }?.toDoubleArray(),
                t["shape_id"].orEmpty())
        }

        val day = DateTimeFormatter.BASIC_ISO_DATE
        val weekly = file("calendar.txt").associateBy { it.getValue("service_id") }
        val exceptions = file("calendar_dates.txt").groupBy { it.getValue("service_id") }
        val services = (weekly.keys + exceptions.keys).associateWith { id ->
            val w = weekly[id]
            val dates = exceptions[id].orEmpty()
            fun of(type: String) = dates.filter { it["exception_type"] == type }.map { LocalDate.parse(it.getValue("date"), day) }.toSet()
            Service(
                listOf("monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday").map { w?.get(it) == "1" },
                w?.let { LocalDate.parse(it.getValue("start_date"), day) } ?: LocalDate.MIN,
                w?.let { LocalDate.parse(it.getValue("end_date"), day) } ?: LocalDate.MIN,
                of("1"), of("2"))
        }

        val transfers = List(stops.size) { HashMap<Int, Int>() }
        // stops close enough to change between on foot, then whatever the feed says, which wins
        for (a in stops.indices) for (b in stops.indices) {
            if (a == b) continue
            val metres = metres(stops[a].place, stops[b].place)
            if (metres <= 250) transfers[a][b] = walkSeconds(metres)
        }
        for (row in file("transfers.txt")) {
            val a = index[row["from_stop_id"]] ?: continue
            val b = index[row["to_stop_id"]] ?: continue
            if (a != b) transfers[a][b] = row["min_transfer_time"]?.toIntOrNull() ?: transfers[a][b] ?: 120
        }
        return Network(stops, trips, services, transfers.map { m -> m.map { Transfer(it.key, it.value) } })
    }

    private fun seconds(time: String) = time.split(":").fold(0) { total, part -> total * 60 + part.trim().toInt() }

    /** CSV with a header row; fields may be quoted. */
    private fun table(text: String): List<Map<String, String>> {
        val lines = text.lineSequence().filter { it.isNotBlank() }.iterator()
        if (!lines.hasNext()) return emptyList()
        val header = fields(lines.next())
        return lines.asSequence().map { line -> header.zip(fields(line)).toMap() }.toList()
    }

    private fun fields(line: String): List<String> {
        if ('"' !in line) return line.split(",")
        val out = ArrayList<String>()
        val field = StringBuilder()
        var quoted = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            when {
                c == '"' && quoted && line.getOrNull(i + 1) == '"' -> { field.append('"'); i++ }
                c == '"' -> quoted = !quoted
                c == ',' && !quoted -> { out.add(field.toString()); field.clear() }
                else -> field.append(c)
            }
            i++
        }
        out.add(field.toString())
        return out
    }
}
