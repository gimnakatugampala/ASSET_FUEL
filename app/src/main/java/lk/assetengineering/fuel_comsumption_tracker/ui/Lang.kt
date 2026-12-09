package lk.assetengineering.fuel_comsumption_tracker.ui

import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import android.content.res.Resources
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import java.util.Locale

/**
 * The tablet's screen language: English or Sinhala. The choice is kept on the tablet (not per storekeeper)
 * and survives "Set up this tablet again". Printed slips stay in English (thermal printers have no Sinhala font).
 */
object Lang {
    const val EN = "en"
    const val SI = "si"
    private const val PREFS = "asset_fuel_ui"

    var code by mutableStateOf(EN)
        private set
    private var loaded = false
    private var cache: Pair<String, Context>? = null

    /** First run follows the tablet's own language when it is Sinhala, otherwise English. */
    fun load(context: Context) {
        if (loaded) return
        loaded = true
        val saved = prefs(context).getString("lang", null)
        code = saved ?: if (Locale.getDefault().language == SI) SI else EN
    }

    fun set(context: Context, value: String) {
        code = value
        cache = null
        prefs(context).edit().putString("lang", value).apply()
    }

    fun locale(value: String = code): Locale = if (value == SI) Locale("si", "LK") else Locale.UK

    /** A string in the chosen language, for code that is not on a screen (sync errors, printer errors). */
    fun str(context: Context, @StringRes id: Int, vararg args: Any): String {
        val app = context.applicationContext ?: context
        val localized = cache?.takeIf { it.first == code }?.second ?: run {
            val config = Configuration(app.resources.configuration).apply { setLocale(locale()) }
            app.createConfigurationContext(config).also { cache = code to it }
        }
        return localized.getString(id, *args)
    }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}

/** Resources in the chosen language; everything else (camera, printing, permissions) goes to the activity. */
private class LocaleContext(base: Context, private val localized: Resources) : ContextWrapper(base) {
    override fun getResources(): Resources = localized
}

/**
 * Gives every screen the chosen language. Switching is instant: no restart, nothing typed is lost,
 * and turning the tablet keeps the language.
 */
@Composable
fun Localized(content: @Composable () -> Unit) {
    val activity = LocalContext.current
    val base = LocalConfiguration.current
    val code = Lang.code
    val config = remember(base, code) { Configuration(base).apply { setLocale(Lang.locale(code)) } }
    val context = remember(config) { LocaleContext(activity, activity.createConfigurationContext(config).resources) }
    CompositionLocalProvider(
        LocalContext provides context,
        LocalConfiguration provides config,
        LocalResources provides context.resources,
        content = content,
    )
}
