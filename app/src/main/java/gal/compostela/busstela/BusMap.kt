package gal.compostela.busstela

import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.content.res.Resources
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.CancellationException
import android.Manifest
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.graphics.toArgb
import gal.compostela.busstela.route.Place
import kotlinx.coroutines.launch
import android.graphics.DashPathEffect
import gal.compostela.busstela.route.Journey
import gal.compostela.busstela.route.Leg
import gal.compostela.busstela.route.metres
import org.osmdroid.util.BoundingBox
import org.osmdroid.views.overlay.Polyline
import org.osmdroid.config.Configuration
import org.osmdroid.events.MapEventsReceiver
import org.osmdroid.views.overlay.MapEventsOverlay
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.FolderOverlay
import org.osmdroid.views.overlay.Marker

/** The user's position: a dot with a soft halo, unlike the numbered buses. */
private fun hereIcon(resources: Resources, color: Int): Drawable {
    val px = (40 * resources.displayMetrics.density).toInt()
    val bitmap = android.graphics.Bitmap.createBitmap(px, px, android.graphics.Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bitmap)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    listOf((color and 0x00FFFFFF or 0x3C000000) to 0.5f, Color.WHITE to 0.24f, color to 0.18f).forEach { (fill, radius) ->
        paint.color = fill
        canvas.drawCircle(px / 2f, px / 2f, px * radius, paint)
    }
    return BitmapDrawable(resources, bitmap)
}

/** A map pin; anchor it at the bottom centre, where its tip is. */
private fun pin(resources: Resources, fill: Int): Drawable {
    val density = resources.displayMetrics.density
    val width = (32 * density).toInt()
    val height = (44 * density).toInt()
    val bitmap = android.graphics.Bitmap.createBitmap(width, height, android.graphics.Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bitmap)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    val edge = 2 * density
    val r = width / 2f - edge
    val cx = width / 2f
    val cy = r + edge
    // a round head narrowing to a point
    val shape = android.graphics.Path().apply {
        moveTo(cx, height - edge)
        cubicTo(cx - r * 0.2f, height - r, cx - r, cy + r * 0.85f, cx - r, cy)
        arcTo(cx - r, cy - r, cx + r, cy + r, 180f, 180f, false)
        cubicTo(cx + r, cy + r * 0.85f, cx + r * 0.2f, height - r, cx, height - edge)
        close()
    }
    paint.style = Paint.Style.STROKE
    paint.strokeWidth = edge * 2
    paint.color = Color.WHITE
    canvas.drawPath(shape, paint)
    paint.style = Paint.Style.FILL
    paint.color = fill
    canvas.drawPath(shape, paint)
    paint.color = Color.WHITE
    canvas.drawCircle(cx, cy, r * 0.38f, paint)
    return BitmapDrawable(resources, bitmap)
}

private fun dot(resources: Resources, fill: Int, label: String, size: Int, text: Int = Color.WHITE): Drawable {
    val px = (size * resources.displayMetrics.density).toInt()
    val bitmap = android.graphics.Bitmap.createBitmap(px, px, android.graphics.Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bitmap)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    paint.color = Color.WHITE
    canvas.drawCircle(px / 2f, px / 2f, px / 2f, paint)
    paint.color = fill
    canvas.drawCircle(px / 2f, px / 2f, px / 2f - px / 10f, paint)
    paint.color = text
    paint.textAlign = Paint.Align.CENTER
    paint.textSize = px * 0.45f
    paint.isFakeBoldText = true
    canvas.drawText(label, px / 2f, px / 2f - (paint.ascent() + paint.descent()) / 2, paint)
    return BitmapDrawable(resources, bitmap)
}

/** OpenStreetMap with the stops (tap to open), the buses, refreshed every 10 s, and the user's position. */
@Composable
fun ColumnScope.BusMap(
    repository: Repository, stops: List<Stop>, target: Place?, open: (Stop) -> Unit, journey: Journey? = null,
    selected: Vehicle? = null, onBus: (Vehicle) -> Unit = {},
    covered: Dp = 0.dp, // how much of the bottom of the map a floating panel hides
    pick: (Double, Double) -> Unit,
) {
    var vehicles by remember { mutableStateOf(emptyList<Vehicle>()) }
    Poll(Unit, 10_000) {
        vehicles = try { repository.vehicles() } catch (e: CancellationException) { throw e } catch (e: Exception) { emptyList() }
    }
    val buses = remember { FolderOverlay() }
    // the feed gives buses no id, so the selected one is followed by taking the closest of its line and direction
    LaunchedEffect(vehicles) {
        val old = selected ?: return@LaunchedEffect
        vehicles.filter { it.line == old.line && it.direction == old.direction }
            .map { it to metres(Place("", old.lat, old.lon), Place("", it.lat, it.lon)) }
            .filter { it.second < 500 }
            .minByOrNull { it.second }
            ?.let { onBus(it.first) }
    }
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val myLocation = stringResource(R.string.my_location)
    val unavailable = stringResource(R.string.no_fix)
    var allowed by remember { mutableStateOf(locationAllowed(context)) }
    var here by remember { mutableStateOf<Place?>(null) }
    var mapView by remember { mutableStateOf<MapView?>(null) }
    // shows the position once permission is there; only the button asks for it
    Poll(allowed, 5_000) { if (allowed) currentLocation(context, myLocation)?.let { here = it } }
    fun goToMe() {
        scope.launch {
            val found = here ?: currentLocation(context, myLocation)
            if (found == null) Toast.makeText(context, unavailable, Toast.LENGTH_SHORT).show()
            else {
                here = found
                mapView?.controller?.animateTo(GeoPoint(found.lat, found.lon), 17.0, null)
            }
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        allowed = locationAllowed(context)
        if (allowed) goToMe()
    }
    // moves to a place once when it is chosen, not on every redraw
    LaunchedEffect(target, mapView) {
        if (target != null) mapView?.controller?.animateTo(GeoPoint(target.lat, target.lon), 18.0, null)
    }
    Box(Modifier.weight(1f).fillMaxWidth()) {
    AndroidView(
        modifier = Modifier.fillMaxSize().clipToBounds(),
        factory = { context ->
            // the OpenStreetMap tile servers require an identifying user agent
            Configuration.getInstance().userAgentValue = context.packageName
            MapView(context).apply {
                setTileSource(TileSourceFactory.MAPNIK)
                setMultiTouchControls(true)
                controller.setZoom(16.0)
                controller.setCenter(GeoPoint(42.8782, -8.5448))
                val icon = dot(resources, Color.DKGRAY, "", 14)
                overlays.add(MapEventsOverlay(object : MapEventsReceiver {
                    override fun singleTapConfirmedHelper(p: GeoPoint) = false
                    override fun longPressHelper(p: GeoPoint): Boolean {
                        pick(p.latitude, p.longitude)
                        return true
                    }
                }))
                stops.forEach { stop ->
                    overlays.add(Marker(this).apply {
                        position = GeoPoint(stop.lat, stop.lon)
                        this.icon = icon
                        setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                        setOnMarkerClickListener { _, _ -> open(stop); true }
                    })
                }
                journey?.let { drawJourney(this, it, colors.onSurfaceVariant.toArgb(), PIN_RED) }
                overlays.add(buses)
                overlays.add(Marker(this).apply {
                    id = HERE
                    this.icon = hereIcon(resources, HERE_BLUE)
                    setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                    setInfoWindow(null)
                    isEnabled = false
                })
                overlays.add(Marker(this).apply {
                    id = TARGET
                    setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                    setInfoWindow(null)
                    isEnabled = false
                })
                mapView = this
                onResume()
            }
        },
        update = { map ->
            buses.items.clear()
            val lines = journey?.legs?.filterIsInstance<Leg.Bus>()?.map { it.line }
            vehicles.filter { lines == null || it.number in lines }.forEach { bus ->
                buses.add(Marker(map).apply {
                    position = GeoPoint(bus.lat, bus.lon)
                    icon = dot(map.resources, parse(bus.color, colors.primary.toArgb()), bus.number, 30,
                        parse(bus.textColor, colors.onPrimary.toArgb()))
                    setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                    setInfoWindow(null)
                    setOnMarkerClickListener { _, _ -> onBus(bus); true }
                })
            }
            map.overlays.filterIsInstance<Marker>().first { it.id == HERE }.let { marker ->
                here?.let { marker.position = GeoPoint(it.lat, it.lon) }
                marker.isEnabled = here != null
            }
            map.overlays.filterIsInstance<Marker>().first { it.id == TARGET }.let { marker ->
                target?.let { marker.position = GeoPoint(it.lat, it.lon) }
                marker.icon = pin(map.resources, PIN_RED)
                marker.isEnabled = target != null
            }
            map.invalidate()
        },
        onRelease = { it.onDetach() },
    )
        // OpenStreetMap's licence asks for its credit on the map
        Surface(Modifier.align(Alignment.BottomStart).padding(bottom = covered), color = colors.surface.copy(alpha = 0.8f)) {
            Text(stringResource(R.string.map_credit), Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                style = MaterialTheme.typography.labelSmall)
        }
        FloatingActionButton(
            onClick = {
                if (locationAllowed(context)) {
                    allowed = true
                    goToMe()
                } else permission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
            },
            modifier = Modifier.align(Alignment.BottomEnd).padding(bottom = covered).padding(16.dp).semantics { contentDescription = myLocation },
        ) { Icon(Icons.Filled.MyLocation, null) }
    }
}

/** Bus legs in their line's colour, walks dotted, a dot where each bus is boarded and left; zooms to fit. */
private fun drawJourney(map: MapView, journey: Journey, walkColor: Int, endColor: Int) {
    val density = map.resources.displayMetrics.density
    fun point(place: Place) = GeoPoint(place.lat, place.lon)
    fun line(path: List<Place>, color: Int, width: Float, dotted: Boolean) = Polyline(map).apply {
        setPoints(path.map(::point))
        outlinePaint.color = color
        outlinePaint.strokeWidth = width * density
        outlinePaint.strokeCap = Paint.Cap.ROUND
        if (dotted) outlinePaint.pathEffect = DashPathEffect(floatArrayOf(1f, 10f * density), 0f)
        setInfoWindow(null)
    }
    fun mark(place: Place, color: Int, size: Int) = Marker(map).apply {
        position = point(place)
        icon = dot(map.resources, color, "", size)
        setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
        setInfoWindow(null)
    }
    for (leg in journey.legs) when (leg) {
        is Leg.Walk -> map.overlays.add(line(leg.path, walkColor, 5f, true))
        is Leg.Bus -> {
            // a white edge keeps pale line colours visible on the map
            map.overlays.add(line(leg.path, Color.WHITE, 10f, false))
            map.overlays.add(line(leg.path, parse(leg.color, walkColor), 7f, false))
        }
    }
    journey.legs.filterIsInstance<Leg.Bus>().forEach { leg ->
        map.overlays.add(mark(leg.from, walkColor, 16))
        map.overlays.add(mark(leg.to, walkColor, 16))
    }
    map.overlays.add(mark(journey.legs.first().from, walkColor, 22))
    map.overlays.add(mark(journey.legs.last().to, endColor, 26).apply {
        icon = pin(map.resources, endColor)
        setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
    })
    val box = BoundingBox.fromGeoPoints(journey.legs.flatMap { it.path }.map(::point))
    map.addOnFirstLayoutListener { _, _, _, _, _ -> map.zoomToBoundingBox(box.increaseByScale(1.3f), false) }
}

private fun parse(hex: String, fallback: Int) = runCatching { Color.parseColor(hex) }.getOrDefault(fallback)

// the colours map users know: blue for where you are, a red pin for where you are going
private const val HERE_BLUE = 0xFF1A73E8.toInt()
private const val PIN_RED = 0xFFD93025.toInt()
private const val HERE = "here"
private const val TARGET = "target"
