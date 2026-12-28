package gal.compostela.busstela

import gal.compostela.busstela.route.Place
import org.junit.Assert.assertEquals
import org.junit.Test

class TextSearchTest {
    private val names = listOf("Rúa de San Pedro de Mezonzo", "Rúa de San Pedro", "Rúa do Hórreo", "Praza de San Roque")

    private fun find(query: String) = matching(names, query) { it }

    @Test fun findsPartOfANameShortestFirst() =
        assertEquals(listOf("Rúa de San Pedro", "Rúa de San Pedro de Mezonzo"), find("san pedro"))

    @Test fun ignoresAccentsAndTheWordForStreet() = assertEquals(listOf("Rúa do Hórreo"), find("calle HORREO"))

    @Test fun wordsMayComeInAnyOrder() = assertEquals(listOf("Praza de San Roque"), find("roque praza"))

    @Test fun piecesOfAStreetAreOneEntryButDistantNamesakesAreTwo() {
        val pieces = listOf(Place("A", 42.880, -8.54), Place("A", 42.881, -8.54), Place("A", 42.882, -8.54), Place("A", 42.920, -8.54))
        assertEquals(listOf(42.881, 42.920), streets(pieces).map { it.lat }.sorted())
    }
}
