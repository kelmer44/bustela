package gal.compostela.busstela

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import gal.compostela.busstela.route.Network
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

private const val API = "https://webapi005.timebus.es/api"
private const val VEHICLES = "https://bus.stela.gal/wp-json/timebus/v1/tiempo-real/vehiculos"
// every named road in and around Santiago, from OpenStreetMap
private const val STREETS = "https://overpass-api.de/api/interpreter?data=" +
    "%5Bout%3Ajson%5D%5Btimeout%3A25%5D%3Bway%5Bhighway%5D%5Bname%5D%2842.80%2C-8.66%2C42.97%2C-8.42%29%3Bout%20tags%20center%3B"
private const val COMPANY = "0001"
private const val SPACING = 1_500L // the service refuses requests that come much faster
private const val DAY = 24 * 60 * 60 * 1000L

/** A result, and whether it came from saved data because the network failed. */
data class Loaded<T>(val value: T, val offline: Boolean = false)

fun today(): LocalDate = LocalDate.now(ZoneId.of("Europe/Madrid"))

class Repository(context: Context) {
    private val dir = File(context.filesDir, "saved").apply { mkdirs() }
    private val prefs = context.getSharedPreferences("prefs", Context.MODE_PRIVATE)
    private val tokenLock = Mutex()
    private var token: String? = null
    private var tokenUntil = 0L

    private val networkLock = Mutex()
    private var network: Network? = null
    private var networkDates = emptyList<LocalDate>()

    init {
        // timetables of past days, and the file an earlier version downloaded
        dir.listFiles()?.filter { it.name == "gtfs.zip" || System.currentTimeMillis() - it.lastModified() > 8 * DAY }
            ?.filter { it.name != "streets" }?.forEach { it.delete() }
    }

    var favourites: Set<String>
        get() = prefs.getStringSet("favourites", emptySet())!!.toSet()
        set(value) { prefs.edit().putStringSet("favourites", value).apply() }

    private class HttpError(val code: Int) : IOException("HTTP $code")

    private fun http(url: String, body: JSONObject? = null, auth: String? = null): String {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 10_000
            c.readTimeout = 30_000
            c.setRequestProperty("User-Agent", "BusCompostela/0.1 (Android)")
            c.setRequestProperty("Content-Type", "application/json")
            if (auth != null) c.setRequestProperty("Authorization", "Bearer $auth")
            if (body != null) {
                c.requestMethod = "POST"
                c.doOutput = true
                c.outputStream.use { it.write(body.toString().toByteArray()) }
            }
            if (c.responseCode !in 200..299) throw HttpError(c.responseCode)
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }

    /** Guest token, the same kind the official app uses before anybody signs in. */
    private suspend fun token(): String = tokenLock.withLock {
        token?.takeIf { System.currentTimeMillis() < tokenUntil } ?: JSONObject(
            http("$API/v3/ventas/auth/invitado", JSONObject().put("codigoEmpresa", COMPANY).put("codigoTerminal", "0223"))
        ).getJSONObject("data").getString("token").also {
            token = it
            tokenUntil = System.currentTimeMillis() + 6 * 60 * 60 * 1000L
        }
    }

    private suspend fun api(path: String, body: JSONObject? = null): String = try {
        http("$API/$path", body, token())
    } catch (e: HttpError) {
        if (e.code != 401) throw e
        token = null
        http("$API/$path", body, token())
    }

    /** Uses the saved copy while younger than [maxAge], and also when the network or the response fails. */
    private suspend fun <T> saved(key: String, maxAge: Long, parse: (String) -> T, fetch: suspend () -> String): Loaded<T> =
        withContext(Dispatchers.IO) {
            val file = File(dir, key)
            if (file.exists() && System.currentTimeMillis() - file.lastModified() < maxAge) {
                runCatching { parse(file.readText()) }.getOrNull()?.let { return@withContext Loaded(it) }
            }
            try {
                val text = fetch()
                val value = parse(text)
                file.writeText(text)
                Loaded(value)
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException || !file.exists()) throw e
                Loaded(parse(file.readText()), offline = true)
            }
        }

    /** How much of the route planning timetable has been downloaded, while it is being downloaded. */
    var downloading by mutableStateOf<Float?>(null)
        private set

    private val pace = Mutex()
    private var pacedAt = 0L

    /** For requests made in bulk: spaced out, and retried after a wait when the service says there were too many. */
    private suspend fun paced(request: suspend () -> String): String = pace.withLock {
        var attempt = 0
        while (true) {
            delay((pacedAt + SPACING - System.currentTimeMillis()).coerceAtLeast(0))
            try {
                return@withLock request().also { pacedAt = System.currentTimeMillis() }
            } catch (e: HttpError) {
                if (e.code != 429 || ++attempt > 3) throw e
                delay(30_000)
            }
        }
        @Suppress("UNREACHABLE_CODE") error("unreachable")
    }

    private suspend fun directions(line: String, date: LocalDate) =
        saved("timetable-$line-$date", DAY, Parse::timetable) {
            paced { api("v3/ventas/horarios/linea", JSONObject().put("CodigoLinea", line).put("Fecha", date.toString())) }
        }.value

    /** Stops and road of a direction. They rarely change, so one departure's are kept for a week. */
    private suspend fun path(direction: Direction, date: LocalDate) =
        saved("path-${direction.code}", 7 * DAY, { Parse.itinerary(it).also { points -> check(points.isNotEmpty()) } }) {
            val service = direction.departures.first().service
            paced { api("Buskbus/ItinerarioServicioDetalle?codigoEmpresa=$COMPANY&IdModeloServicioDetalle=$service&fecha=$date") }
        }.value

    /** One direction of a line with today's departures, for following a bus. */
    suspend fun direction(line: String, code: String): Network? {
        val date = today()
        val details = lines().value.find { it.code == line } ?: return null
        val direction = directions(line, date).find { it.code == code } ?: return null
        val data = LineDirection(details, code, direction.name, path(direction, date), mapOf(date to direction.departures.map { it.time }))
        return withContext(Dispatchers.Default) { buildNetwork(stops().value, listOf(data)) }
    }

    /** The timetable for route planning, put together from every line's departures and one path per direction. */
    suspend fun network(): Network = networkLock.withLock {
        val now = LocalDateTime.now(ZoneId.of("Europe/Madrid"))
        // in the small hours, yesterday's last buses may still be running
        val dates = if (now.hour < 2) listOf(now.toLocalDate().minusDays(1), now.toLocalDate()) else listOf(now.toLocalDate())
        network?.takeIf { networkDates == dates }?.let { return@withLock it }
        try {
            downloading = 0f
            val lines = lines().value
            val timetables = dates.flatMap { date -> lines.map { date to it } }
                .mapIndexed { i, (date, line) ->
                    Triple(date, line, directions(line.code, date)).also { downloading = 0.25f * (i + 1) / (lines.size * dates.size) }
                }
            val grouped = timetables.flatMap { (date, line, found) -> found.map { Triple(date, line, it) } }
                .groupBy { it.third.code }.values.toList()
            val data = grouped.mapIndexed { i, days ->
                val (date, line, direction) = days.last()
                val starts = days.associate { (day, _, d) -> day to d.departures.map { it.time } }
                LineDirection(line, direction.code, direction.name, path(direction, date), starts)
                    .also { downloading = 0.25f + 0.75f * (i + 1) / grouped.size }
            }
            val all = stops().value
            withContext(Dispatchers.Default) { buildNetwork(all, data) }.also {
                check(it.trips.isNotEmpty())
                network = it
                networkDates = dates
            }
        } finally {
            downloading = null
        }
    }

    suspend fun streets() = saved("streets", 30 * DAY, { streets(Parse.streetPieces(it)).also { found -> check(found.isNotEmpty()) } }) {
        http(STREETS)
    }

    suspend fun lines() = saved("lines", DAY, Parse::lines) { api("v3/ventas/lineas/activas") }

    suspend fun stops() = saved("stops", DAY, Parse::stops) { api("v3/ventas/paradas/empresa") }

    suspend fun timetable(line: String): Loaded<List<Direction>> {
        val date = today().toString()
        return saved("timetable-$line-$date", DAY, Parse::timetable) {
            api("v3/ventas/horarios/linea", JSONObject().put("CodigoLinea", line).put("Fecha", date))
        }
    }

    suspend fun itinerary(service: Int): Loaded<List<Point>> {
        val date = today().toString()
        return saved("itinerary-$service-$date", DAY, Parse::itinerary) {
            api("Buskbus/ItinerarioServicioDetalle?codigoEmpresa=$COMPANY&IdModeloServicioDetalle=$service&fecha=$date")
        }
    }

    suspend fun arrivals(stop: String): List<Arrival> = withContext(Dispatchers.IO) {
        val body = JSONObject().put("codigosParada", JSONArray().put(stop)).put("tipoLinea", "U")
        Parse.arrivals(api("v3/ventas/tiempo-real/paradas", body), stop)
    }

    /** Minutes to the next bus of [line] at each of [stops] that has one announced. */
    suspend fun minutes(line: String, stops: List<String>): Map<String, Int> = withContext(Dispatchers.IO) {
        val body = JSONObject().put("codigosParada", JSONArray(stops)).put("tipoLinea", "U")
        val response = api("v3/ventas/tiempo-real/paradas", body)
        stops.mapNotNull { stop -> Parse.arrivals(response, stop).firstOrNull { it.line == line }?.let { stop to it.minutes } }.toMap()
    }

    suspend fun vehicles(): List<Vehicle> = withContext(Dispatchers.IO) { Parse.vehicles(http(VEHICLES)) }
}
