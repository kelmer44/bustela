package gal.compostela.busstela

import android.os.Bundle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.Icons
import androidx.compose.foundation.shape.CircleShape
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import gal.compostela.busstela.route.Journey
import gal.compostela.busstela.route.LocalRoutePlanner
import gal.compostela.busstela.route.Place
import gal.compostela.busstela.route.RoutePlanner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private sealed interface Screen {
    data class Tab(val index: Int) : Screen
    data class PickPlace(val isFrom: Boolean) : Screen
    data class OnMap(val journey: Journey, val destination: String) : Screen
    data class StopDetail(val stop: Stop) : Screen
    data class LineDetail(val line: Line) : Screen
    data class Trip(val line: Line, val departure: Departure) : Screen
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val repository = Repository(applicationContext)
        // the one place that chooses how routes are planned
        val planner: RoutePlanner = LocalRoutePlanner(repository::network)
        setContent {
            // downloads the route planning timetable ahead of the first search, which reports any failure
            LaunchedEffect(Unit) {
                try { repository.network() } catch (e: CancellationException) { throw e } catch (e: Exception) { }
            }
            AppTheme { App(repository, planner) }
        }
    }
}

private const val HOME = 0
private const val STOPS = 1
private const val MAP = 2
private const val ROUTE = 3

private class Destination(val label: Int, val icon: ImageVector)

private val destinations = listOf(
    Destination(R.string.home, Icons.Filled.Home),
    Destination(R.string.stops, Icons.Filled.Place),
    Destination(R.string.map, Icons.Filled.Map),
    Destination(R.string.route, Icons.Filled.Directions),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun App(repository: Repository, planner: RoutePlanner) {
    var stack by remember { mutableStateOf(listOf<Screen>(Screen.Tab(HOME))) }
    var favourites by remember { mutableStateOf(repository.favourites) }
    var query by remember { mutableStateOf("") }
    val route = remember { RouteState() }
    val map = remember { MapState() }
    val push = { s: Screen -> stack = stack + s }
    val back = { stack = stack.dropLast(1) }
    BackHandler(stack.size > 1) { back() }
    val screen = stack.last()

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    val title = when (screen) {
                        is Screen.Tab -> stringResource(if (screen.index == HOME) R.string.app_name else destinations[screen.index].label)
                        is Screen.OnMap -> stringResource(R.string.route)
                        is Screen.PickPlace -> stringResource(if (screen.isFrom) R.string.from else R.string.to)
                        is Screen.StopDetail -> screen.stop.name
                        is Screen.LineDetail -> stringResource(R.string.line_title, screen.line.number)
                        is Screen.Trip -> stringResource(R.string.line_title, screen.line.number) + " · " + screen.departure.time
                    }
                    Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                },
                navigationIcon = {
                    if (stack.size > 1) IconButton(back) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back))
                    }
                },
                actions = {
                    if (screen is Screen.StopDetail) {
                        val code = screen.stop.code
                        val favourite = code in favourites
                        IconToggleButton(favourite, {
                            favourites = if (favourite) favourites - code else favourites + code
                            repository.favourites = favourites
                        }) {
                            Icon(if (favourite) Icons.Filled.Star else Icons.Filled.StarBorder,
                                stringResource(if (favourite) R.string.remove_favourite else R.string.add_favourite))
                        }
                    }
                },
            )
        },
        bottomBar = {
            NavigationBar {
                val selected = (stack.first() as Screen.Tab).index
                destinations.forEachIndexed { i, destination ->
                    NavigationBarItem(selected = i == selected, onClick = { stack = listOf(Screen.Tab(i)) },
                        icon = { Icon(destination.icon, null) }, label = { Text(stringResource(destination.label)) })
                }
            }
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            when (screen) {
                is Screen.Tab -> when (screen.index) {
                    HOME -> Home(repository, favourites, { push(Screen.StopDetail(it)) }, { push(Screen.LineDetail(it)) })
                    STOPS -> Load(Unit, { repository.stops() }) { stops ->
                        StopSearch(stops, query, { query = it }) { push(Screen.StopDetail(it)) }
                    }
                    MAP -> Load(Unit, { repository.stops() }) { stops ->
                        MapScreen(repository, stops, map, open = { push(Screen.StopDetail(it)) }) { destination ->
                            route.to = destination
                            stack = listOf(Screen.Tab(ROUTE))
                        }
                    }
                    else -> RouteScreen(planner, repository.downloading, route, show = { push(Screen.OnMap(it, route.to?.name.orEmpty())) }) { isFrom ->
                        query = ""
                        push(Screen.PickPlace(isFrom))
                    }
                }
                is Screen.PickPlace -> Load(Unit, { repository.stops() }) { stops ->
                    val choose = { place: Place? ->
                        if (screen.isFrom) route.from = place else route.to = place
                        back()
                    }
                    StopSearch(stops, query, { query = it }, onMyLocation = if (screen.isFrom) ({ choose(null) }) else null) {
                        choose(Place(it.name, it.lat, it.lon))
                    }
                }
                // the map on top, the steps below it
                is Screen.OnMap -> Column {
                    BusMap(repository, emptyList(), null, {}, screen.journey) { _, _ -> }
                    Column(Modifier.heightIn(max = 260.dp).verticalScroll(rememberScrollState()).padding(8.dp)) {
                        JourneyCard(screen.journey, screen.destination)
                    }
                }
                is Screen.StopDetail -> StopDetail(repository, screen.stop)
                is Screen.LineDetail -> LineDetail(repository, screen.line) { push(Screen.Trip(screen.line, it)) }
                is Screen.Trip -> Load(screen.departure, { repository.itinerary(screen.departure.service) }) { points ->
                    Load(Unit, { repository.stops() }) { stops ->
                        LazyColumn {
                            items(points.filter { it.stop != null }) { p ->
                                ListItem(
                                    headlineContent = { Text(p.stopName) },
                                    trailingContent = { Text(p.time) },
                                    modifier = Modifier.clickable { stops.find { it.code == p.stop }?.let { push(Screen.StopDetail(it)) } },
                                )
                                HorizontalDivider()
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Favourite stops with their next buses, then every line. */
@Composable
private fun Home(repository: Repository, favourites: Set<String>, openStop: (Stop) -> Unit, openLine: (Line) -> Unit) {
    // the lines stay usable if the stops cannot be loaded
    val stops by produceState(emptyList<Stop>()) {
        value = try { repository.stops().value } catch (e: CancellationException) { throw e } catch (e: Exception) { emptyList() }
    }
    Load(Unit, { repository.lines() }) { lines ->
        val mine = stops.filter { it.code in favourites }.sortedBy { it.name }
        LazyColumn {
            item { SectionTitle(stringResource(R.string.favourite_stops)) }
            if (favourites.isEmpty()) item { Message(stringResource(R.string.no_favourites)) }
            items(mine, key = { "stop-" + it.code }) { stop -> FavouriteCard(repository, stop, lines) { openStop(stop) } }
            item { SectionTitle(stringResource(R.string.lines)) }
            items(lines, key = { "line-" + it.code }) { line ->
                ListItem(
                    leadingContent = { Badge(line.number, line.color, line.textColor) },
                    headlineContent = { Text(line.name) },
                    modifier = Modifier.clickable { openLine(line) },
                )
                HorizontalDivider()
            }
            item { Text(stringResource(R.string.unofficial), Modifier.padding(16.dp), style = MaterialTheme.typography.bodySmall) }
        }
    }
}

@Composable
private fun SectionTitle(text: String) =
    Text(text, Modifier.padding(start = 16.dp, top = 16.dp, bottom = 8.dp), color = MaterialTheme.colorScheme.primary,
        style = MaterialTheme.typography.titleSmall)

@Composable
private fun StopSearch(
    stops: List<Stop>, query: String, onQuery: (String) -> Unit, onMyLocation: (() -> Unit)? = null, open: (Stop) -> Unit,
) {
    val found = remember(stops, query) {
        if (query.isBlank()) stops.sortedBy { it.name } else matching(stops, query) { it.name }
    }
    Column {
        OutlinedTextField(query, onQuery, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            singleLine = true, shape = CircleShape, placeholder = { Text(stringResource(R.string.search_stops)) },
            leadingIcon = { Icon(Icons.Filled.Search, null) })
        LazyColumn {
            if (onMyLocation != null) item {
                ListItem(
                    leadingContent = { Icon(Icons.Filled.MyLocation, null) },
                    headlineContent = { Text(stringResource(R.string.my_location)) },
                    modifier = Modifier.clickable(onClick = onMyLocation),
                )
                HorizontalDivider()
            }
            items(found, key = { it.code }) { s ->
                ListItem(
                    headlineContent = { Text(s.name) },
                    trailingContent = { Text(s.code) },
                    modifier = Modifier.clickable { open(s) },
                )
                HorizontalDivider()
            }
        }
    }
}

/** Loads once per [key], with loading, error and offline states. */
@Composable
private fun <T> Load(key: Any, load: suspend () -> Loaded<T>, content: @Composable (T) -> Unit) {
    var attempt by remember(key) { mutableIntStateOf(0) }
    var result by remember(key) { mutableStateOf<Result<Loaded<T>>?>(null) }
    LaunchedEffect(key, attempt) {
        result = null
        result = try { Result.success(load()) } catch (e: CancellationException) { throw e } catch (e: Exception) { Result.failure(e) }
    }
    val r = result
    when {
        r == null -> Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        r.isFailure -> Column {
            Message(stringResource(R.string.error))
            FilledTonalButton({ attempt++ }, Modifier.padding(horizontal = 16.dp)) {
                Icon(Icons.Filled.Refresh, null, Modifier.size(ButtonDefaults.IconSize))
                Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                Text(stringResource(R.string.retry))
            }
        }
        else -> Column {
            val loaded = r.getOrThrow()
            if (loaded.offline) Surface(color = MaterialTheme.colorScheme.tertiaryContainer) {
                Row(Modifier.fillMaxWidth().padding(16.dp, 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.CloudOff, null)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.offline))
                }
            }
            content(loaded.value)
        }
    }
}

/** Repeats [block] every [millis] while the screen is visible. */
@Composable
fun Poll(key: Any, millis: Long, block: suspend () -> Unit) {
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(key, owner) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                block()
                delay(millis)
            }
        }
    }
}

/** Live arrivals; null while loading. The boolean says whether the last request failed. */
@Composable
fun arrivals(repository: Repository, stop: Stop): Pair<List<Arrival>?, Boolean> {
    var list by remember(stop.code) { mutableStateOf<List<Arrival>?>(null) }
    var failed by remember(stop.code) { mutableStateOf(false) }
    Poll(stop.code, 30_000) {
        try {
            list = repository.arrivals(stop.code)
            failed = false
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // old minutes would be misleading, so drop them
            list = null
            failed = true
        }
    }
    return list to failed
}

@Composable
fun minutesText(m: Int) = when {
    m <= 0 -> stringResource(R.string.now)
    // a long wait reads better as a time of day
    m >= 60 -> LocalTime.now(ZoneId.of("Europe/Madrid")).plusMinutes(m.toLong()).format(DateTimeFormatter.ofPattern("HH:mm"))
    else -> stringResource(R.string.min, m)
}

@Composable
private fun FavouriteCard(repository: Repository, stop: Stop, lines: List<Line>, open: () -> Unit) {
    val (list, failed) = arrivals(repository, stop)
    ElevatedCard(open, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stop.name, style = MaterialTheme.typography.titleMedium)
            when {
                failed -> Text(stringResource(R.string.error))
                list == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                list.isEmpty() -> Text(stringResource(R.string.no_arrivals))
                else -> Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    list.take(3).forEach { a ->
                        val line = lines.find { it.code == a.line }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Badge(a.number, line?.color, line?.textColor)
                            Spacer(Modifier.width(4.dp))
                            Text(minutesText(a.minutes))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StopDetail(repository: Repository, stop: Stop) {
    val (list, failed) = arrivals(repository, stop)
    Load(Unit, { repository.lines() }) { lines ->
        LazyColumn {
            when {
                failed -> item { Message(stringResource(R.string.error)) }
                list == null -> item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                list.isEmpty() -> item { Message(stringResource(R.string.no_arrivals)) }
                else -> items(list) { a ->
                    val line = lines.find { it.code == a.line }
                    ListItem(
                        leadingContent = { Badge(a.number, line?.color, line?.textColor) },
                        headlineContent = { Text(line?.name ?: a.description) },
                        trailingContent = { Text(minutesText(a.minutes), style = MaterialTheme.typography.titleMedium) },
                    )
                    HorizontalDivider()
                }
            }
        }
    }
}

@Composable
private fun LineDetail(repository: Repository, line: Line, open: (Departure) -> Unit) {
    Load(line.code, { repository.timetable(line.code) }) { directions ->
        LazyColumn {
            item {
                ListItem(
                    leadingContent = { Badge(line.number, line.color, line.textColor) },
                    headlineContent = { Text(line.name) },
                )
            }
            item {
                Column(Modifier.padding(horizontal = 16.dp)) {
                    Text(stringResource(R.string.today), style = MaterialTheme.typography.titleMedium)
                    val period = holidayPeriod(today())
                    if (period != null) HolidayNotice(period, Modifier.padding(top = 8.dp))
                    else Text(stringResource(R.string.holiday_note), style = MaterialTheme.typography.bodySmall)
                }
            }
            if (directions.isEmpty()) item { Message(stringResource(R.string.no_service)) }
            directions.forEach { d ->
                item { SectionTitle(d.name) }
                item {
                    FlowRow(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        d.departures.forEach { AssistChip({ open(it) }, label = { Text(it.time) }) }
                    }
                }
            }
        }
    }
}

private fun color(hex: String?, fallback: Color) =
    runCatching { Color(android.graphics.Color.parseColor(hex)) }.getOrDefault(fallback)

/** A line number in that line's own colours. */
@Composable
fun Badge(number: String, background: String?, text: String?) {
    Surface(
        shape = MaterialTheme.shapes.small,
        color = color(background, MaterialTheme.colorScheme.primary),
        contentColor = color(text, MaterialTheme.colorScheme.onPrimary),
    ) {
        Text(number, Modifier.widthIn(min = 40.dp).padding(horizontal = 6.dp, vertical = 4.dp),
            textAlign = TextAlign.Center, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
fun Message(text: String) = Text(text, Modifier.padding(16.dp))
