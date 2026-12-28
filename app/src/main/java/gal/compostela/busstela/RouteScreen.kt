package gal.compostela.busstela

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.TripOrigin
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import gal.compostela.busstela.route.Journey
import gal.compostela.busstela.route.Leg
import gal.compostela.busstela.route.Place
import gal.compostela.busstela.route.RoutePlanner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.coroutines.resume

/** What the route tab remembers while the user visits other screens. A null [from] means the current location. */
class RouteState {
    var from by mutableStateOf<Place?>(null)
    var to by mutableStateOf<Place?>(null)
    var journeys by mutableStateOf<List<Journey>?>(null)
    var plannedFor by mutableStateOf<Pair<Place?, Place?>?>(null)
}

fun locationAllowed(context: Context) = listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
    .any { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }

@SuppressLint("MissingPermission")
suspend fun currentLocation(context: Context, name: String): Place? {
    if (!locationAllowed(context)) return null
    val manager = context.getSystemService(LocationManager::class.java)
    for (provider in listOf(LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER)) {
        val location: android.location.Location? = runCatching<android.location.Location?> {
            if (!manager.isProviderEnabled(provider)) return@runCatching null
            withTimeoutOrNull(8_000) {
                suspendCancellableCoroutine<android.location.Location?> { continuation ->
                    val cancel = android.os.CancellationSignal()
                    continuation.invokeOnCancellation { cancel.cancel() }
                    LocationManagerCompat.getCurrentLocation(manager, provider, cancel, ContextCompat.getMainExecutor(context)) {
                        continuation.resume(it)
                    }
                }
            }
        }.getOrNull()
        if (location != null) return Place(name, location.latitude, location.longitude)
    }
    return null
}

@Composable
fun RouteScreen(planner: RoutePlanner, downloading: Float?, state: RouteState, show: (Journey) -> Unit, pick: (isFrom: Boolean) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var job by remember { mutableStateOf<Job?>(null) }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<Int?>(null) }
    val myLocation = stringResource(R.string.my_location)
    // results belong to the places they were computed for
    val journeys = state.journeys.takeIf { state.plannedFor == state.from to state.to }

    fun search() {
        val to = state.to ?: return
        val from = state.from
        job?.cancel()
        job = scope.launch {
            busy = true
            problem = null
            try {
                val start = from ?: currentLocation(context, myLocation)
                if (start == null) problem = R.string.no_location
                else {
                    state.journeys = planner.plan(start, to, LocalDateTime.now(ZoneId.of("Europe/Madrid")))
                    state.plannedFor = from to to
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                problem = R.string.error
            }
            busy = false
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { search() }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            OutlinedCard(Modifier.fillMaxWidth()) {
                ListItem(
                    leadingContent = { Icon(Icons.Filled.TripOrigin, null) },
                    overlineContent = { Text(stringResource(R.string.from)) },
                    headlineContent = { Text(state.from?.name ?: myLocation) },
                    modifier = Modifier.clickable { pick(true) },
                )
                HorizontalDivider()
                ListItem(
                    leadingContent = { Icon(Icons.Filled.Place, null) },
                    overlineContent = { Text(stringResource(R.string.to)) },
                    headlineContent = { Text(state.to?.name ?: stringResource(R.string.choose_destination)) },
                    modifier = Modifier.clickable { pick(false) },
                )
            }
            Spacer(Modifier.height(8.dp))
            Button({
                if (state.from == null && !locationAllowed(context)) {
                    permission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                } else search()
            }, Modifier.fillMaxWidth(), enabled = state.to != null && !busy) { Text(stringResource(R.string.find_routes)) }
        }
        holidayPeriod(today())?.let { period -> item { HolidayNotice(period) } }
        val failure = problem
        when {
            busy -> item {
                if (downloading == null) Message(stringResource(R.string.loading)) else Column {
                    Message(stringResource(R.string.downloading, (downloading * 100).toInt()))
                    LinearProgressIndicator({ downloading }, Modifier.fillMaxWidth())
                }
            }
            failure != null -> item { Message(stringResource(failure)) }
            journeys != null -> {
                if (journeys.isEmpty()) item { Message(stringResource(R.string.no_route)) }
                else item { Text(stringResource(R.string.planned_note), style = MaterialTheme.typography.bodySmall) }
                items(journeys) { JourneyCard(it, state.to?.name.orEmpty()) { show(it) } }
            }
        }
    }
}

private val clock = DateTimeFormatter.ofPattern("HH:mm")

@Composable
fun JourneyCard(journey: Journey, destination: String, onClick: () -> Unit = {}) {
    Card(onClick, Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val summary = if (journey.rides == 0) stringResource(R.string.walk_only) else stringResource(R.string.changes, journey.rides - 1)
            Text("${journey.depart.format(clock)} – ${journey.arrive.format(clock)}   $summary", fontWeight = FontWeight.Bold)
            journey.legs.forEach { leg ->
                when (leg) {
                    is Leg.Walk -> Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.AutoMirrored.Filled.DirectionsWalk, null)
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.walk_to, leg.minutes,
                            if (leg === journey.legs.last()) destination else leg.to.name))
                    }
                    is Leg.Bus -> Row(verticalAlignment = Alignment.CenterVertically) {
                        Badge(leg.line, leg.color, leg.textColor)
                        Spacer(Modifier.width(8.dp))
                        Column {
                            Text("${leg.start.format(clock)} ${leg.from.name}")
                            Text("${leg.end.format(clock)} ${leg.to.name}")
                            Text(stringResource(R.string.ride, leg.stops, leg.headsign),
                                style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
    }
}
