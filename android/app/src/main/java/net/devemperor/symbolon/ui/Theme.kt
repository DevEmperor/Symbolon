package net.devemperor.symbolon.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.sp

/** One dark look: the phone is looked at sideways, often in a dim room, and must not outshine the PC. */
object Palette {
    const val BACKGROUND = 0xff0e0c0f.toInt()
    const val SURFACE = 0xff18151a.toInt()
    const val RAISED = 0xff262229.toInt()
    const val ACCENT = 0xffe5484d.toInt()
    const val ACCENT_STRONG = 0xffb3282f.toInt()
    const val TEXT = 0xfff1eff1.toInt()
    const val TEXT_DIM = 0xffb3adb4.toInt()
    const val TEXT_FAINT = 0xff8d868f.toInt()
}

@Composable
fun SymbolonTheme(content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = darkColorScheme(
        primary = Color(Palette.ACCENT),
        onPrimary = Color.White,
        primaryContainer = Color(Palette.ACCENT_STRONG),
        onPrimaryContainer = Color.White,
        secondaryContainer = Color(0xff3a2326),
        onSecondaryContainer = Color(0xffffb4b2),
        background = Color(Palette.BACKGROUND),
        onBackground = Color(Palette.TEXT),
        surface = Color(Palette.BACKGROUND),
        onSurface = Color(Palette.TEXT),
        onSurfaceVariant = Color(Palette.TEXT_DIM),
        surfaceVariant = Color(Palette.RAISED),
        surfaceContainer = Color(Palette.SURFACE),
        surfaceContainerHigh = Color(Palette.RAISED),
        surfaceContainerHighest = Color(Palette.RAISED),
        outline = Color(Palette.TEXT_FAINT),
        outlineVariant = Color(0xff3a353d),
    ),
    // the letters stand a little closer than in Material
    typography = Typography().run {
        copy(
            bodyLarge = bodyLarge.copy(letterSpacing = 0.1.sp), bodyMedium = bodyMedium.copy(letterSpacing = 0.1.sp), bodySmall = bodySmall.copy(letterSpacing = 0.1.sp),
            labelLarge = labelLarge.copy(letterSpacing = 0.sp),
        )
    },
    content = content,
)
