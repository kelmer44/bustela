package gal.compostela.busstela

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import java.time.LocalDate

private const val TIMETABLES = "https://bus.stela.gal/horarios/"
private const val CHRISTMAS_2026 =
    "https://bus.stela.gal/horarios-especiais-do-bus-urbano-os-dias-24-25-e-31-de-decembro-e-1-de-xaneiro/"

/** Shown with scheduled times around holidays. */
@Composable
fun HolidayNotice(period: HolidayPeriod, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val date = today()
    val special = date >= LocalDate.of(2026, 12, 23) && date <= LocalDate.of(2027, 1, 1)
    Card(modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
        Column(Modifier.padding(start = 16.dp, top = 12.dp, end = 16.dp, bottom = 4.dp)) {
            Row {
                Icon(Icons.Filled.Warning, null)
                Spacer(Modifier.width(12.dp))
                Text(stringResource(when (period) {
                    HolidayPeriod.CHRISTMAS -> R.string.notice_christmas
                    HolidayPeriod.EASTER -> R.string.notice_easter
                    HolidayPeriod.HOLIDAY -> R.string.notice_holiday
                }), style = MaterialTheme.typography.bodyMedium)
            }
            TextButton({
                runCatching {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(if (special) CHRISTMAS_2026 else TIMETABLES)))
                }
            }) { Text(stringResource(R.string.official_times)) }
        }
    }
}
