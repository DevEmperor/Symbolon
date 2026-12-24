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
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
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
import org.json.JSONArray
import org.json.JSONObject

/** Every section has its own colour, the same on the PC and here: the eye finds the page before the words are read. */
enum class Hue { AMBER, MOSS, PETROL, BLUE, VIOLET, ROSE;
    companion object {
        fun of(name: String) = entries.find { it.name.equals(name, ignoreCase = true) } ?: ROSE
    }
}

/** The colours of one theme, dark or light, out of `design/themes.json`. */
@Immutable
class Colours(val dark: Boolean, private val from: JSONObject, accent: Color? = null) {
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
    val warn = get("warn")
    val good = get("good")

    /** For words and signs. */
    val accent: Color
    /** Behind white words. */
    val fill: Color
    /** Behind [accent]. */
    val soft: Color

    init {
        if (from.has("fill")) {
            this.accent = get("accent")
            fill = get("fill")
            soft = get("soft")
        } else {
            // the accent of the phone, made readable
            val own = accent ?: Color(0xffe5484d)
            soft = lerp(card, own, if (dark) 0.26f else 0.14f)
            this.accent = readable(own, listOf(card, tile, ground, soft, pcTile, phoneTile))
            fill = readable(own, listOf(Color.White))
        }
    }

    private val plates = Hue.entries.associateWith { get(it.name.lowercase() + "Plate") }
    private val hues = Hue.entries.associateWith { get(it.name.lowercase()) }

    /** The ground on which a sign in the colour of a section stands. */
    fun plate(hue: Hue) = plates.getValue(hue)
    fun hue(hue: Hue) = hues.getValue(hue)

    private fun contrast(a: Color, b: Color): Float {
        val x = a.luminance()
        val y = b.luminance()
        return (maxOf(x, y) + 0.05f) / (minOf(x, y) + 0.05f)
    }

    private fun readable(colour: Color, grounds: List<Color>): Color {
        val to = if (grounds.first().luminance() < 0.2f) Color.White else Color.Black
        for (step in 0..50) lerp(colour, to, step / 50f).let { now -> if (grounds.all { contrast(now, it) >= 4.6f }) return now }
        return to
    }
}

/** One of the themes to choose from. */
class Theme(from: JSONObject) {
    val id: String = from.getString("id")
    val name: String = from.getString("name")
    private val dark = from.getJSONObject("dark")
    private val light = from.getJSONObject("light")
    /** Has no accent of its own but takes the one of the phone. */
    val follows = !dark.has("fill")

    fun colours(dark: Boolean, accent: Color?) = Colours(dark, if (dark) this.dark else light, accent)

    companion object {
        @Volatile private var all: List<Theme>? = null

        fun all(context: Context): List<Theme> = all ?: context.assets.open("themes.json").use { it.readBytes().decodeToString() }
            .let(::JSONArray).let { list -> List(list.length()) { Theme(list.getJSONObject(it)) } }.also { all = it }

        fun find(context: Context, id: String) = all(context).let { all -> all.find { it.id == id } ?: all.first() }
    }
}

/** What the wallpaper of the phone has given it. */
fun systemAccent(context: Context): Color? =
    if (Build.VERSION.SDK_INT >= 31) Color(context.getColor(android.R.color.system_accent1_500)) else null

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
        set(theme.colours(true, systemAccent(context)), theme.colours(true, systemAccent(context)))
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
    val c = remember(settings.theme, dark) {
        val theme = Theme.find(context, settings.theme)
        val accent = systemAccent(context)
        theme.colours(dark, accent).also { Palette.set(it, theme.colours(true, accent)) }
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
