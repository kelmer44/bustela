package gal.compostela.busstela

import gal.compostela.busstela.route.Place
import gal.compostela.busstela.route.metres
import java.text.Normalizer

/** Lower case without accents. */
fun plain(s: String) = Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "").lowercase()

// words for "street" that people type whether or not the name has them, in either language
private val generic = setOf("rua", "calle")

/**
 * The [items] whose name contains every word of [query], in any order, ignoring case and accents. Names containing the
 * query as written come first, then shorter ones.
 */
fun <T> matching(items: List<T>, query: String, name: (T) -> String): List<T> {
    val typed = plain(query).split(Regex("\\s+")).filter { it.isNotEmpty() }
    val words = typed.filter { it !in generic }.ifEmpty { typed }
    val phrase = words.joinToString(" ")
    return items.map { it to plain(name(it)) }
        .filter { (_, n) -> words.all { it in n } }
        .sortedWith(compareBy({ (_, n) -> phrase !in n }, { (_, n) -> n.length }, { (_, n) -> n }))
        .map { it.first }
}

/**
 * A map has a street in many pieces. Makes one entry of the pieces with a name, placed on the middle piece; pieces more
 * than 1 km from the others are a different street with the same name.
 */
fun streets(pieces: List<Place>): List<Place> = pieces.groupBy { it.name }.values.flatMap { named ->
    val groups = ArrayList<MutableList<Place>>()
    for (piece in named) {
        val near = groups.filter { group -> group.any { metres(it, piece) < 1000 } }
        val merged = mutableListOf(piece)
        near.forEach { merged.addAll(it) }
        groups.removeAll(near.toSet())
        groups.add(merged)
    }
    groups.map { group ->
        val middle = Place("", group.sumOf { it.lat } / group.size, group.sumOf { it.lon } / group.size)
        group.minBy { metres(it, middle) }
    }
}
