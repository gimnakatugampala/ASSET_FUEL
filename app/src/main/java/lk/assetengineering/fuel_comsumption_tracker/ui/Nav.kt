package lk.assetengineering.fuel_comsumption_tracker.ui

import androidx.annotation.StringRes
import androidx.compose.runtime.mutableStateListOf
import lk.assetengineering.fuel_comsumption_tracker.R
import lk.assetengineering.fuel_comsumption_tracker.data.Asset
import lk.assetengineering.fuel_comsumption_tracker.data.Movement
import lk.assetengineering.fuel_comsumption_tracker.data.Signoff
import lk.assetengineering.fuel_comsumption_tracker.data.Site
import java.io.File

/** Where fuel goes when it is given from the store. */
sealed interface Target {
    data class ToAsset(val asset: Asset) : Target
    data class ToSite(val site: Site) : Target
}

enum class Job { Give, Outside }

/**
 * Who signs the first box of the slip, with the job titles offered under the name. The titles are saved
 * and printed in English; the screen shows them in the chosen language (see jobTitleName).
 */
enum class Party(@StringRes val label: Int, @StringRes val short: Int, val titles: List<String>) {
    Driver(R.string.party_driver, R.string.party_driver_short, listOf("Driver", "Operator")),
    Collector(R.string.party_collector, R.string.party_collector_short, listOf("Driver", "Site supervisor", "Helper")),
    Delivery(R.string.party_delivery, R.string.party_delivery_short, listOf("Bowser driver", "Supplier")),
    Carrier(R.string.party_carrier, R.string.party_carrier_short, listOf("Driver", "Helper")),
}

/** Screen name of a saved job title. */
@StringRes
fun jobTitleRes(title: String): Int? = when (title) {
    "Driver" -> R.string.title_driver
    "Operator" -> R.string.title_operator
    "Site supervisor" -> R.string.title_site_supervisor
    "Helper" -> R.string.title_helper
    "Bowser driver" -> R.string.title_bowser_driver
    "Supplier" -> R.string.title_supplier
    "Supervisor" -> R.string.title_supervisor
    "Site engineer" -> R.string.title_site_engineer
    "Manager" -> R.string.title_manager
    else -> null
}

sealed interface Route {
    data object Home : Route
    /** Every job that is not Give or Add: outside fuel, stock check, past slips and so on. */
    data object More : Route
    data class Choose(val job: Job) : Route
    /** The list behind "Choose": vehicles and machines, or the sites that take fuel in barrels. */
    data class Pick(val job: Job, val sites: Boolean) : Route
    data class Found(val job: Job, val asset: Asset) : Route
    data class Litres(val target: Target, val method: String) : Route
    data class Confirm(val target: Target, val method: String, val litresMl: Long, val reading: String, val note: String,
                       val workSite: String? = null) : Route
    /** The last step of Add fuel and Outside fuel: both sign, then the slip is saved by [save]. */
    data class Sign(
        val context: String, val heading: String, val litresMl: Long, val details: List<String>, val party: Party,
        val assetId: String?, val keeperRole: String, val save: (Signoff) -> Movement,
    ) : Route
    data class Saved(val movementId: String) : Route
    data object Receive : Route
    data class Outside(val asset: Asset, val method: String) : Route
    data object OutsideChoice : Route
    data object Purchase : Route
    data object Transfer : Route
    data object Barrels : Route
    data class Barrel(val barrelId: String) : Route
    data object Count : Route
    data class Meter(val storeId: String) : Route
    data object Slips : Route
    data class Slip(val movementId: String) : Route
    data class Fix(val movementId: String) : Route
    data class AddPhoto(val movementId: String) : Route
    data class History(val asset: Asset) : Route
    data object Settings : Route
}

class Nav {
    val stack = mutableStateListOf<Route>(Route.Home)
    val current: Route get() = stack.last()
    /** Told the key of each screen that leaves the stack, so its typed-in state is forgotten. */
    var onDrop: (String) -> Unit = {}

    /** A key for the top screen's saved state. Going back to it restores what was typed. */
    val currentKey: String get() = keyAt(stack.size - 1)

    private fun keyAt(index: Int) = "$index:${stack[index]::class.simpleName}"

    private fun dropTo(size: Int) {
        while (stack.size > size) {
            onDrop(keyAt(stack.size - 1))
            stack.removeAt(stack.size - 1)
        }
    }

    fun go(route: Route) { stack.add(route) }
    fun back() { if (stack.size > 1) dropTo(stack.size - 1) }
    fun home() { dropTo(1) }
    /** Replace the whole flow with one screen, so Back from "Saved" never re-opens the entry form. */
    fun finish(route: Route) { dropTo(1); stack.add(route) }
}

/** Things only the activity can do: camera, scanner, permissions, printing. */
class Actions(
    val scanQr: (onResult: (String?) -> Unit) -> Unit,
    val takePhoto: (onResult: (File?) -> Unit) -> Unit,
    val print: (movementId: String, reprint: Boolean, onDone: (String?) -> Unit) -> Unit,
    val askBluetooth: (onDone: () -> Unit) -> Unit,
)
