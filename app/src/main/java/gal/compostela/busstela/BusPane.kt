package gal.compostela.busstela

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Place
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import gal.compostela.busstela.route.NetworkStop
import kotlinx.coroutines.CancellationException

private const val SHOWN = 4

/** The tapped bus: its line, where it is going and its next few stops with live minutes. */
@Composable
fun BusPane(repository: Repository, bus: Vehicle, open: (stopCode: String) -> Unit, close: () -> Unit) {
    // null while loading; a failure leaves the pane saying the stops are unavailable
    var result by remember(bus.line, bus.direction) { mutableStateOf<Result<gal.compostela.busstela.route.Network?>?>(null) }
    LaunchedEffect(bus.line, bus.direction) {
        result = try { Result.success(repository.direction(bus.line, bus.direction)) } catch (e: CancellationException) { throw e } catch (e: Exception) { Result.failure(e) }
    }
    val network = result?.getOrNull()
    val progress = remember(network, bus) { network?.let { progress(it, bus) } }
    // a few more than shown, as the first may turn out to have been passed
    val next: List<NetworkStop> = progress?.next.orEmpty().take(SHOWN + 2)
    var minutes by remember(bus.line, bus.direction) { mutableStateOf(emptyMap<String, Int>()) }
    Poll(next.map { it.id }, 30_000) {
        if (next.isNotEmpty()) minutes = try {
            repository.minutes(bus.line, next.map { it.id })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emptyMap()
        }
    }

    FloatingPanel {
        Column(Modifier.fillMaxWidth()) {
            ListItem(
                overlineContent = { PaneTitle(stringResource(R.string.bus)) },
                leadingContent = { Badge(bus.number, bus.color, bus.textColor) },
                headlineContent = {
                    Text(when {
                        progress != null -> stringResource(R.string.towards, progress.headsign)
                        result == null -> stringResource(R.string.loading)
                        else -> stringResource(R.string.no_direction)
                    })
                },
                supportingContent = { if (progress != null) Text(stringResource(R.string.next_stops)) },
                trailingContent = { IconButton(close) { Icon(Icons.Filled.Close, stringResource(R.string.clear)) } },
            )
            stillAhead(next) { minutes[it.id] }.take(SHOWN).forEach { stop ->
                Row(
                    Modifier.fillMaxWidth().clickable { open(stop.id) }.padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(stop.place.name, Modifier.weight(1f))
                    minutes[stop.id]?.let { Text(minutesText(it), style = MaterialTheme.typography.labelLarge) }
                }
            }
        }
    }
}

/** Says what kind of thing was tapped. */
@Composable
private fun PaneTitle(text: String) =
    Text(text, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleSmall)

/** The tapped stop and its next buses. */
@Composable
fun StopPane(repository: Repository, stop: Stop, open: () -> Unit, close: () -> Unit) {
    val (list, failed) = arrivals(repository, stop)
    // the colours of the lines; badges fall back to the theme's without them
    val lines by produceState(emptyList<Line>()) {
        value = try { repository.lines().value } catch (e: CancellationException) { throw e } catch (e: Exception) { emptyList() }
    }
    FloatingPanel {
        Column(Modifier.fillMaxWidth()) {
            ListItem(
                overlineContent = { PaneTitle(stringResource(R.string.stop)) },
                leadingContent = { Icon(Icons.Filled.Place, null) },
                headlineContent = { Text(stop.name) },
                trailingContent = { IconButton(close) { Icon(Icons.Filled.Close, stringResource(R.string.clear)) } },
            )
            when {
                failed -> Message(stringResource(R.string.error))
                list == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                list.isEmpty() -> Message(stringResource(R.string.no_arrivals))
                else -> list.take(SHOWN).forEach { a ->
                    val line = lines.find { it.code == a.line }
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Badge(a.number, line?.color, line?.textColor)
                        Spacer(Modifier.width(12.dp))
                        Text(line?.name ?: a.description, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.width(12.dp))
                        Text(minutesText(a.minutes), style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
            // the stop's own screen has every arrival and the favourite star
            TextButton(open, Modifier.padding(horizontal = 8.dp)) { Text(stringResource(R.string.see_stop)) }
        }
    }
}

/** A card that lies over the map. */
@Composable
fun FloatingPanel(content: @Composable () -> Unit) = Surface(
    Modifier.padding(12.dp), shape = MaterialTheme.shapes.extraLarge, tonalElevation = 3.dp, shadowElevation = 6.dp,
) {
    // scrolls if a small screen cannot hold it all
    Box(Modifier.verticalScroll(rememberScrollState())) { content() }
}
