package gal.compostela.busstela

import org.junit.Assert.assertEquals
import org.junit.Test

class ParseTest {
    @Test fun arrivalsAreFilteredByStopAndSorted() {
        fun row(stop: String, minutes: Int) =
            """{"codigoParada":"$stop","codigoLinea":"000003","codigoLineaPanel":"3","descripcionLinea":"x","minutos":$minutes}"""
        val json = """{"data":{"tiempos":[${row("000002", 25)},${row("000001", 1)},${row("000002", 4)}]}}"""
        assertEquals(listOf(4, 25), Parse.arrivals(json, "000002").map { it.minutes })
    }

    @Test fun repeatedDeparturesAreListedOnce() {
        val json = """{"data":{"trayectos":[{"nombre":"A - B","modelosServicioDetalle":[
            {"idModeloServicioDetalle":2,"horaInicio":"07:30"},
            {"idModeloServicioDetalle":3,"horaInicio":"07:30"},
            {"idModeloServicioDetalle":1,"horaInicio":"07:00"}]}]}}"""
        assertEquals(listOf("07:00", "07:30"), Parse.timetable(json).single().departures.map { it.time })
    }
}
