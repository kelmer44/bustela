package gal.compostela.busstela

import android.content.Context
import android.location.Address
import android.location.Geocoder
import android.os.Build
import gal.compostela.busstela.route.Place
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.IOException
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

// a box around the municipality of Santiago de Compostela
private const val SOUTH = 42.80
private const val WEST = -8.66
private const val NORTH = 42.97
private const val EAST = -8.42

/**
 * Streets and places matching [query] in Santiago, from the phone's own geocoder. On phones with Google services the
 * query goes to Google. Throws if there is no geocoder or it cannot be reached.
 */
@Suppress("DEPRECATION") // the blocking call is the only one before Android 13
suspend fun searchStreet(context: Context, query: String): List<Place> {
    if (!Geocoder.isPresent()) throw IOException("No geocoder")
    val geocoder = Geocoder(context, Locale.getDefault())
    val found: List<Address> = withTimeout(15_000) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) suspendCancellableCoroutine { continuation ->
            geocoder.getFromLocationName(query, 8, SOUTH, WEST, NORTH, EAST, object : Geocoder.GeocodeListener {
                override fun onGeocode(addresses: MutableList<Address>) = continuation.resume(addresses)
                override fun onError(errorMessage: String?) = continuation.resumeWithException(IOException(errorMessage))
            })
        } else withContext(Dispatchers.IO) { geocoder.getFromLocationName(query, 8, SOUTH, WEST, NORTH, EAST).orEmpty() }
    }
    return found
        // the box is only a hint to some geocoders
        .filter { it.hasLatitude() && it.hasLongitude() && it.latitude in SOUTH..NORTH && it.longitude in WEST..EAST }
        // a match for the whole town means the street was not found
        .filter { it.thoroughfare != null || it.featureName != it.locality }
        .map { Place(it.getAddressLine(0) ?: it.featureName.orEmpty(), it.latitude, it.longitude) }
        .distinct()
}
