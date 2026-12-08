package lk.assetengineering.fuel_comsumption_tracker.ui

import androidx.compose.runtime.mutableStateListOf
import lk.assetengineering.fuel_comsumption_tracker.data.Asset
import lk.assetengineering.fuel_comsumption_tracker.data.Site
import java.io.File

/** Where fuel goes when it is given from the store. */
sealed interface Target {
    data class ToAsset(val asset: Asset) : Target
    data class ToSite(val site: Site) : Target
}

enum class Job { Give, Outside }

sealed interface Route {
    data object Home : Route
    data class Choose(val job: Job) : Route
    data class Found(val job: Job, val asset: Asset) : Route
    data class Litres(val target: Target, val method: String) : Route
    data class Confirm(val target: Target, val method: String, val litresMl: Long, val reading: String, val note: String) : Route
    data class Saved(val movementId: String) : Route
    data object Receive : Route
    data class Outside(val asset: Asset, val method: String) : Route
    data object Count : Route
    data object Slips : Route
    data class Slip(val movementId: String) : Route
    data class Fix(val movementId: String) : Route
    data class History(val asset: Asset) : Route
    data object Settings : Route
}

class Nav {
    val stack = mutableStateListOf<Route>(Route.Home)
    val current: Route get() = stack.last()
    fun go(route: Route) { stack.add(route) }
    fun back() { if (stack.size > 1) stack.removeAt(stack.size - 1) }
    fun home() { stack.clear(); stack.add(Route.Home) }
    /** Replace the whole flow with one screen, so Back from "Saved" never re-opens the entry form. */
    fun finish(route: Route) { stack.clear(); stack.add(Route.Home); stack.add(route) }
}

/** Things only the activity can do: camera, scanner, permissions, printing. */
class Actions(
    val scanQr: (onResult: (String?) -> Unit) -> Unit,
    val takePhoto: (onResult: (File?) -> Unit) -> Unit,
    val print: (movementId: String, reprint: Boolean, onDone: (String?) -> Unit) -> Unit,
    val askBluetooth: (onDone: () -> Unit) -> Unit,
)
