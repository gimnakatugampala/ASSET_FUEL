package lk.assetengineering.fuel_comsumption_tracker.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import lk.assetengineering.fuel_comsumption_tracker.R
import lk.assetengineering.fuel_comsumption_tracker.data.Movement

/** Words the data layer keeps in English (they are stored and printed), shown here in the screen language. */

@Composable
fun barrelStatusName(status: String): String = when (status) {
    "at_station" -> stringResource(R.string.barrel_at_station)
    "in_transit" -> stringResource(R.string.barrel_in_transit)
    "at_site" -> stringResource(R.string.barrel_at_site)
    "in_use" -> stringResource(R.string.barrel_in_use)
    "empty" -> stringResource(R.string.barrel_empty)
    "lost" -> stringResource(R.string.barrel_lost)
    "disposed" -> stringResource(R.string.barrel_disposed)
    else -> status
}

/** "LN-3374", or "Site KDW" for fuel given into barrels at a site. */
@Composable
fun targetName(m: Movement): String = m.assetPlate ?: m.siteCode?.let { stringResource(R.string.site_x, it) } ?: ""

/** Tablet.meterDue gives "Start of day" or "End of day". */
@Composable
fun meterDueName(due: String): String =
    if (due == "End of day") stringResource(R.string.meter_end_of_day) else stringResource(R.string.meter_start_of_day)

/** Numbers and a point only, at most [max] characters. */
fun digits(text: String, max: Int) = text.filter { it.isDigit() || it == '.' }.take(max)
