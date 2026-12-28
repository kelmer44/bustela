package gal.compostela.busstela

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Directions
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import gal.compostela.busstela.route.Place
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch

/** What the map tab remembers while the user visits other screens. */
class MapState {
    var query by mutableStateOf("")
    var target by mutableStateOf<Place?>(null)
    var bus by mutableStateOf<Vehicle?>(null)
    var stop by mutableStateOf<Stop?>(null)

    /** One pane at a time, for a stop or a bus. */
    fun select(stop: Stop? = null, bus: Vehicle? = null) {
        this.stop = stop
        this.bus = bus
    }
}

/** The map with a street search above it. [routeTo] is called with a destination. */
@Composable
fun MapScreen(repository: Repository, stops: List<Stop>, state: MapState, open: (Stop) -> Unit, routeTo: (Place) -> Unit) {
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val scope = rememberCoroutineScope()
    var job by remember { mutableStateOf<Job?>(null) }
    var busy by remember { mutableStateOf(false) }
    var results by remember { mutableStateOf<List<Place>?>(null) }
    // suggestions show while the user is typing, not after a place is chosen
    var typing by remember { mutableStateOf(false) }
    // null while loading, empty if it could not be loaded
    val streets by produceState<List<Place>?>(null) {
        value = try { repository.streets().value } catch (e: CancellationException) { throw e } catch (e: Exception) { emptyList() }
    }
    val suggestions = remember(streets, state.query) {
        if (state.query.isBlank()) emptyList() else matching(streets.orEmpty(), state.query) { it.name }
    }
    var failed by remember { mutableStateOf(false) }
    val pinned = stringResource(R.string.map_point)

    fun dismiss() {
        job?.cancel()
        busy = false
        results = null
        failed = false
        typing = false
    }
    // for what the street list lacks, such as house numbers; only on the search key, as geocoders are not for every letter
    fun search() {
        val query = state.query.trim()
        if (query.isEmpty()) return
        dismiss()
        keyboard?.hide()
        focus.clearFocus()
        if (suggestions.isNotEmpty()) {
            typing = true
            return
        }
        job = scope.launch {
            busy = true
            try {
                results = searchStreet(context, query)
            } catch (e: TimeoutCancellationException) {
                failed = true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failed = true
            }
            busy = false
        }
    }
    BackHandler(results != null || failed || typing) { dismiss() }

    BackHandler(state.bus != null || state.stop != null) { state.select() }

    Column {
        OutlinedTextField(
            state.query, { state.query = it; dismiss(); typing = true },
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            singleLine = true, shape = CircleShape,
            placeholder = { Text(stringResource(R.string.search_street)) },
            leadingIcon = { Icon(Icons.Filled.Search, null) },
            trailingIcon = {
                if (state.query.isNotEmpty()) IconButton({ state.query = ""; state.target = null; dismiss() }) {
                    Icon(Icons.Filled.Close, stringResource(R.string.clear))
                }
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { search() }),
        )
        if (busy || (typing && streets == null)) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (failed) Message(stringResource(R.string.search_failed))
        (results ?: suggestions.takeIf { typing && it.isNotEmpty() })?.let { found ->
            if (found.isEmpty()) Message(stringResource(R.string.no_street))
            found.take(5).forEach { place ->
                ListItem(
                    leadingContent = { Icon(Icons.Filled.Place, null) },
                    headlineContent = { Text(place.name) },
                    modifier = Modifier.clickable {
                        state.target = place
                        state.query = place.name
                        keyboard?.hide()
                        focus.clearFocus()
                        dismiss()
                    },
                )
                HorizontalDivider()
            }
        }
        Text(stringResource(R.string.long_press), Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            style = MaterialTheme.typography.bodySmall)
        // the panels float over the map, which keeps its size; the map's button and credit move above them
        var panelHeight by remember { mutableIntStateOf(0) }
        Box(Modifier.weight(1f)) {
            Column(Modifier.fillMaxSize()) {
                BusMap(repository, stops, state.target, { state.select(stop = it) }, selected = state.bus,
                    onBus = { state.select(bus = it) },
                    covered = with(LocalDensity.current) { panelHeight.toDp() }) { lat, lon ->
                    routeTo(Place(pinned, lat, lon))
                }
            }
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().onSizeChanged { panelHeight = it.height }) {
                val bus = state.bus
                val stop = state.stop
                val target = state.target
                when {
                    bus != null -> BusPane(repository, bus, open = { code -> stops.find { it.code == code }?.let(open) }) { state.select() }
                    stop != null -> StopPane(repository, stop, open = { open(stop) }) { state.select() }
                    target != null -> FloatingPanel {
                        ListItem(
                            headlineContent = { Text(target.name) },
                            trailingContent = {
                                FilledTonalButton({ routeTo(target) }) {
                                    Icon(Icons.Filled.Directions, null, Modifier.size(ButtonDefaults.IconSize))
                                    Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                                    Text(stringResource(R.string.route))
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}
