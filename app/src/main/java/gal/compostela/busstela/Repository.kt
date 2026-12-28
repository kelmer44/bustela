package gal.compostela.busstela

import android.content.Context
import gal.compostela.busstela.route.Gtfs
import gal.compostela.busstela.route.Network
import kotlinx.coroutines.Dispatchers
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
import java.time.ZoneId

private const val API = "https://webapi005.timebus.es/api"
private const val VEHICLES = "https://bus.stela.gal/wp-json/timebus/v1/tiempo-real/vehiculos"
private const val GTFS = "https://buses-compostela.github.io/gtfs.zip"
// every named road in and around Santiago, from OpenStreetMap
private const val STREETS = "https://overpass-api.de/api/interpreter?data=" +
    "%5Bout%3Ajson%5D%5Btimeout%3A25%5D%3Bway%5Bhighway%5D%5Bname%5D%2842.80%2C-8.66%2C42.97%2C-8.42%29%3Bout%20tags%20center%3B"
private const val COMPANY = "0001"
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
    private var networkAt = 0L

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

    /**
     * The timetable for route planning: the community GTFS feed (https://buses-compostela.github.io), because the STELA
     * service would need hundreds of requests to give the time of every bus at every stop.
     */
    suspend fun network(): Network = networkLock.withLock {
        network?.takeIf { System.currentTimeMillis() - networkAt < DAY } ?: withContext(Dispatchers.IO) {
            val file = File(dir, "gtfs.zip")
            if (!file.exists() || System.currentTimeMillis() - file.lastModified() >= DAY) {
                val part = File(dir, "gtfs.part")
                try {
                    val c = URL(GTFS).openConnection() as HttpURLConnection
                    c.connectTimeout = 10_000
                    c.readTimeout = 30_000
                    try {
                        if (c.responseCode != 200) throw HttpError(c.responseCode)
                        c.inputStream.use { input -> part.outputStream().use { input.copyTo(it) } }
                    } finally {
                        c.disconnect()
                    }
                    // only replace the saved copy with one that can be read
                    part.inputStream().use { check(Gtfs.read(it).trips.isNotEmpty()) }
                    part.renameTo(file)
                } catch (e: Exception) {
                    if (!file.exists()) throw e
                } finally {
                    part.delete()
                }
            }
            file.inputStream().use { Gtfs.read(it) }
        }.also { network = it; networkAt = System.currentTimeMillis() }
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
