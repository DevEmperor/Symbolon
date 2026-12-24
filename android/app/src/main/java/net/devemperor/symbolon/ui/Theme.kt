package net.devemperor.symbolon.ui

import android.content.Context
import android.os.Build
import android.provider.Settings as SystemSettings
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.core.graphics.drawable.toDrawable
import androidx.core.view.WindowCompat
import net.devemperor.symbolon.Appearance
import net.devemperor.symbolon.Hub
import net.devemperor.symbolon.R
import org.json.JSONObject
import kotlin.math.abs

/** What a note or a button can be coloured with. Whatever has not been given a colour has the one of the theme. */
enum class Hue { THEME, AMBER, MOSS, PETROL, BLUE, VIOLET, ROSE;
    companion object {
        fun of(name: String) = entries.find { it.name.equals(name, ignoreCase = true) } ?: THEME
    }
}

/** The colours of one theme, dark or light: its greys and the one tint it has. */
@Immutable
class Colours(val dark: Boolean, greys: JSONObject, tint: JSONObject) {
    private val from = JSONObject(greys, greys.keys().asSequence().toList().toTypedArray()).apply { for (name in tint.keys()) put(name, tint.get(name)) }
    private fun get(name: String) = Color(android.graphics.Color.parseColor(from.getString(name)))

    val ground = get("ground")
    val rail = get("rail")
    val card = get("card")
    /** What can be pressed on a card. */
    val tile = get("tile")
    /** What can be pressed without a card behind it. */
    val key = if (dark) tile else card
    val top = get("top")
    val line = get("line")
    val edge = get("edge")
    /** The half of the token that stays with the PC. */
    val pc = get("pc")
    val pcTile = get("pcTile")
    val pcMark = get("pcMark")
    /** The half that stays with the phone. */
    val phone = get("phone")
    val phoneTile = get("phoneTile")
    val phoneMark = get("phoneMark")
    val text = get("text")
    val dim = get("dim")
    val faint = get("faint")
    /** The only colour that no theme changes, for what went wrong. */
    val warn = get("warn")

    /** For words and signs. */
    val accent = get("accent")
    /** Behind white words. */
    val fill = get("fill")
    /** Behind [accent] where something is chosen. */
    val soft = get("soft")
    /** Behind a sign in the colour of the [accent]. */
    val plate = get("plate")

    private val pens = Hue.entries.associateWith { if (it == Hue.THEME) accent else get(it.name.lowercase()) }
    private val penPlates = Hue.entries.associateWith { if (it == Hue.THEME) plate else get(it.name.lowercase() + "Plate") }

    fun pen(hue: Hue) = pens.getValue(hue)
    fun penPlate(hue: Hue) = penPlates.getValue(hue)
}

/** A colour in all the strengths that a page needs. */
class Tint(from: JSONObject) {
    val id: String = from.getString("id")
    val dark: JSONObject = from.getJSONObject("dark")
    val light: JSONObject = from.getJSONObject("light")
    val fill = Color(android.graphics.Color.parseColor(light.getString("fill")))
    /** What the left half of the app's icon is painted with. */
    val icon = android.graphics.Color.parseColor(from.getJSONArray("icon").getString(0))
}

/** One of the themes to choose from. */
class Theme(from: JSONObject, private val tints: List<Tint>) {
    val id: String = from.getString("id")
    val name: String = from.getString("name")
    private val tint = from.getString("tint")
    private val dark = from.getJSONObject("dark")
    private val light = from.getJSONObject("light")

    /** [own] is the tint for the theme that has none of its own. */
    fun tint(context: Context, own: String): Tint {
        val id = when (tint) {
            "system" -> systemTint(context, tints)
            "own" -> own
            else -> tint
        }
        return tints.find { it.id == id } ?: tints.last()
    }

    fun colours(context: Context, dark: Boolean, own: String) =
        tint(context, own).let { if (dark) Colours(true, this.dark, it.dark) else Colours(false, light, it.light) }

    /** All of them, out of `design/themes.json`. */
    class Book(val themes: List<Theme>, val tints: List<Tint>)

    companion object {
        /** The theme whose tint the user picks. */
        const val OWN = "own"
        @Volatile private var book: Book? = null

        fun book(context: Context): Book = book ?: JSONObject(context.assets.open("themes.json").use { it.readBytes().decodeToString() }).let { json ->
            val tints = json.getJSONArray("tints").let { list -> List(list.length()) { Tint(list.getJSONObject(it)) } }
            Book(json.getJSONArray("themes").let { list -> List(list.length()) { Theme(list.getJSONObject(it), tints) } }, tints)
        }.also { book = it }

        fun find(context: Context, id: String) = book(context).themes.let { all -> all.find { it.id == id } ?: all.first() }
    }
}

/** The tint that comes closest to what the wallpaper has given to the phone. */
private fun systemTint(context: Context, tints: List<Tint>): String {
    if (Build.VERSION.SDK_INT < 31) return tints.last().id
    fun hsv(colour: Int) = FloatArray(3).also { android.graphics.Color.colorToHSV(colour, it) }
    val wanted = hsv(context.getColor(android.R.color.system_accent1_500))
    // too pale to have a hue
    if (wanted[1] < 0.12f) return "grey"
    return tints.map { it.id to hsv(it.fill.toArgb()) }.filter { it.second[1] >= 0.12f }
        .minBy { (_, hsv) -> abs(hsv[0] - wanted[0]).let { minOf(it, 360 - it) } }.first
}

val LocalColours = staticCompositionLocalOf<Colours> { error("Outside of the theme") }
/** Somebody has switched the animations off, here or in Android. */
val LocalCalm = staticCompositionLocalOf { false }

val colours: Colours @Composable get() = LocalColours.current

@OptIn(ExperimentalTextApi::class)
val Commissioner = FontFamily(listOf(FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold).map { weight ->
    Font(R.font.commissioner, weight, variationSettings = FontVariation.Settings(FontVariation.weight(weight.weight)))
})

/** For the views that are drawn without Compose, and for the terminal, which stays dark in any case. */
object Palette {
    @Volatile var now: Colours? = null
        private set
    @Volatile var terminal: Colours? = null
        private set

    fun load(context: Context) {
        if (now != null) return
        val settings = Hub.of(context).settings.value
        val theme = Theme.find(context, settings.theme)
        theme.colours(context, true, settings.ownTint).let { set(it, it) }
    }

    fun set(now: Colours, terminal: Colours) {
        this.now = now
        this.terminal = terminal
    }

    val TERMINAL_TEXT get() = terminal?.text?.toArgb() ?: 0xfff2edeb.toInt()
    val TERMINAL_GROUND get() = terminal?.ground?.toArgb() ?: 0xff14100f.toInt()
    val TERMINAL_ACCENT get() = terminal?.accent?.toArgb() ?: 0xffff817c.toInt()
}

@Composable
fun SymbolonTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val settings by Hub.of(context).settings.collectAsState()
    val dark = when (settings.appearance) {
        Appearance.SYSTEM -> isSystemInDarkTheme()
        Appearance.DARK -> true
        Appearance.LIGHT -> false
    }
    val c = remember(settings.theme, settings.ownTint, dark) {
        val theme = Theme.find(context, settings.theme)
        theme.colours(context, dark, settings.ownTint).also { Palette.set(it, theme.colours(context, true, settings.ownTint)) }
    }
    val calm = settings.calm || remember { SystemSettings.Global.getFloat(context.contentResolver, SystemSettings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }
    SymbolonTheme(c, calm, content)
}

/** With colours of its own, for the pictures of the themes. */
@Composable
fun SymbolonTheme(c: Colours, calm: Boolean = LocalCalm.current, content: @Composable () -> Unit) {
    val scheme = remember(c) {
        (if (c.dark) darkColorScheme() else lightColorScheme()).copy(
            primary = c.accent, onPrimary = if (c.dark) c.ground else Color.White,
            primaryContainer = c.fill, onPrimaryContainer = Color.White,
            secondaryContainer = c.soft, onSecondaryContainer = c.accent,
            background = c.ground, onBackground = c.text, surface = c.ground, onSurface = c.text, onSurfaceVariant = c.dim,
            surfaceVariant = c.tile, surfaceContainerLowest = c.ground, surfaceContainerLow = c.card, surfaceContainer = c.top,
            surfaceContainerHigh = c.top, surfaceContainerHighest = c.tile, surfaceTint = Color.Transparent,
            outline = c.edge, outlineVariant = c.line, error = c.warn,
        )
    }
    MaterialTheme(scheme, typography = type) {
        CompositionLocalProvider(LocalColours provides c, LocalCalm provides calm, LocalContentColor provides c.text) { content() }
    }
}

/** The bars of Android over the page have to be readable, whichever theme is chosen here. */
@Composable
fun Bars(dark: Boolean = colours.dark) {
    val window = LocalActivity.current?.window ?: return
    val ground = colours.ground.toArgb()
    // turning the phone brings back what was set in the beginning
    val turned = LocalConfiguration.current
    LaunchedEffect(dark, ground, turned) {
        WindowCompat.getInsetsController(window, window.decorView).run {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }
        // seen while the phone is turned and behind the keyboard
        window.setBackgroundDrawable(ground.toDrawable())
    }
}

private val type = Typography().run {
    fun TextStyle.own() = copy(fontFamily = Commissioner)
    Typography(
        displayLarge.own(), displayMedium.own(), displaySmall.own(), headlineLarge.own(), headlineMedium.own(), headlineSmall.own(),
        titleLarge.own(), titleMedium.own(), titleSmall.own(), bodyLarge.own(), bodyMedium.own(), bodySmall.own(), labelLarge.own(), labelMedium.own(), labelSmall.own(),
    )
}

/** Numbers that change must not make the words beside them jump. */
val tabular: TextStyle @Composable get() = LocalTextStyle.current.copy(fontFeatureSettings = "tnum")
