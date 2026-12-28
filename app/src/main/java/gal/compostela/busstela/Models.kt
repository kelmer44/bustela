package gal.compostela.busstela

import gal.compostela.busstela.route.Place
import org.json.JSONArray
import org.json.JSONObject

data class Line(val code: String, val number: String, val name: String, val color: String, val textColor: String)
data class Stop(val code: String, val name: String, val lat: Double, val lon: Double)
data class Arrival(val line: String, val number: String, val description: String, val minutes: Int)
data class Vehicle(
    val line: String, val number: String, val lat: Double, val lon: Double, val color: String, val textColor: String,
    val direction: String = "", val heading: Int = 0, val speed: Int = 0,
)
data class Departure(val service: Int, val time: String)
data class Direction(val name: String, val departures: List<Departure>, val code: String = "")
data class Point(val lat: Double, val lon: Double, val stop: String?, val stopName: String, val time: String)

private fun <T> JSONArray.map(f: (JSONObject) -> T): List<T> = (0 until length()).map { f(getJSONObject(it)) }

/** Parsers for the responses of the service behind the STELA Bus app. */
object Parse {
    fun lines(json: String) = JSONObject(json).getJSONObject("data").getJSONArray("lineas").map {
        Line(it.getString("codigo"), it.getString("codigoPanel"), it.getString("nombre"),
            it.optString("colorFondo", "#1F5FA8"), it.optString("colorTexto", "#FFFFFF"))
    }

    fun stops(json: String) = JSONObject(json).getJSONObject("data").getJSONArray("paradas").map {
        Stop(it.getString("codigo"), it.getString("nombreLargo"), it.getDouble("latitud"), it.getDouble("longitud"))
    }

    fun arrivals(json: String, stop: String) = JSONObject(json).getJSONObject("data").getJSONArray("tiempos")
        .map { it }
        .filter { it.getString("codigoParada") == stop }
        .map { Arrival(it.getString("codigoLinea"), it.getString("codigoLineaPanel"), it.optString("descripcionLinea"), it.getInt("minutos")) }
        .sortedBy { it.minutes }

    fun vehicles(json: String) = JSONObject(json).getJSONObject("data").getJSONArray("vehiculos")
        .map { it }
        .filter { it.optString("codigoEmpresa") == "0001" }
        .map { Vehicle(it.getString("codigoLinea"), it.getString("codigoLineaPanel"), it.getDouble("latitud"), it.getDouble("longitud"),
            it.optString("colorFondo"), it.optString("colorTexto"),
            it.optString("codigoTrayecto"), it.optInt("rumbo"), it.optInt("velocidad")) }

    /** Named roads from the Overpass API, one entry per piece of road. */
    fun streetPieces(json: String) = JSONObject(json).getJSONArray("elements").map {
        val center = it.getJSONObject("center")
        Place(it.getJSONObject("tags").getString("name"), center.getDouble("lat"), center.getDouble("lon"))
    }

    fun timetable(json: String): List<Direction> {
        val data = JSONObject(json).optJSONObject("data") ?: return emptyList()
        val directions = data.optJSONArray("trayectos") ?: return emptyList()
        return directions.map { d ->
            Direction(d.getString("nombre"), d.getJSONArray("modelosServicioDetalle")
                .map { Departure(it.getInt("idModeloServicioDetalle"), it.getString("horaInicio")) }
                // the service sometimes lists the same departure twice
                .distinctBy { it.time }
                .sortedBy { it.time }, d.optString("codigoTrayecto"))
        }.filter { it.departures.isNotEmpty() }
    }

    fun itinerary(json: String) = JSONObject(json).getJSONArray("data").map {
        Point(it.getDouble("latitud"), it.getDouble("longitud"),
            if (it.has("codigoParada") && !it.isNull("codigoParada")) it.getString("codigoParada") else null,
            it.optString("nombreParada"), it.optString("horaPaso"))
    }
}
