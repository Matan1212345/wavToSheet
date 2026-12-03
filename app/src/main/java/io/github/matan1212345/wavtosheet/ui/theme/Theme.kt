package io.github.matan1212345.wavtosheet.ui.theme

import android.provider.Settings as SystemSettings
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import io.github.matan1212345.wavtosheet.data.Settings
import io.github.matan1212345.wavtosheet.data.ThemeMode

/** False when the system's animation scale is 0 or the in-app *Animations* switch is off. */
val LocalAnimations = staticCompositionLocalOf { true }

/** True in dark mode with *Pure black* on: decorative gradients are off. */
val LocalPureBlack = staticCompositionLocalOf { false }

/** Tabular figures, for anything that counts (times, sizes, percentages). */
fun TextStyle.tabular(): TextStyle = copy(fontFeatureSettings = "tnum")

@Composable
fun isDark(settings: Settings): Boolean = when (settings.themeMode) {
    ThemeMode.LIGHT -> false
    ThemeMode.DARK -> true
    ThemeMode.SYSTEM -> isSystemInDarkTheme()
}

/**
 * The app theme: dynamic color from the wallpaper, or a scheme generated from the accent. A [seed]
 * (a song's color) tints a hero screen with its own generated scheme.
 */
@Composable
fun AppTheme(settings: Settings, seed: Int? = null, content: @Composable () -> Unit) {
    val dark = isDark(settings)
    val context = LocalContext.current
    val pureBlack = dark && settings.pureBlack
    val scheme = remember(dark, pureBlack, settings.dynamicColor, settings.accent, seed) {
        when {
            seed != null -> SchemeGenerator.scheme(seed, dark, pureBlack).toColorScheme(dark)
            settings.dynamicColor -> {
                val s = if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
                if (pureBlack) s.pureBlack() else s
            }
            else -> SchemeGenerator.scheme(settings.accent, dark, pureBlack).toColorScheme(dark)
        }
    }
    val systemAnimations = remember {
        SystemSettings.Global.getFloat(context.contentResolver, SystemSettings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f
    }
    CompositionLocalProvider(
        LocalAnimations provides (settings.animations && systemAnimations),
        LocalPureBlack provides pureBlack,
    ) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}

private fun ColorScheme.pureBlack(): ColorScheme = copy(
    background = Color.Black,
    surface = Color.Black,
    surfaceDim = Color.Black,
    surfaceContainerLowest = Color.Black,
    surfaceContainerLow = Color(0xFF0A0A0C),
    surfaceContainer = Color(0xFF111114),
    surfaceContainerHigh = Color(0xFF18181B),
    surfaceContainerHighest = Color(0xFF1F1F23),
)

private fun SchemeGenerator.Scheme.toColorScheme(dark: Boolean): ColorScheme {
    fun c(argb: Int) = Color(argb)
    return if (dark) {
        darkColorScheme(
            primary = c(primary), onPrimary = c(onPrimary), primaryContainer = c(primaryContainer),
            onPrimaryContainer = c(onPrimaryContainer), inversePrimary = c(inversePrimary),
            secondary = c(secondary), onSecondary = c(onSecondary), secondaryContainer = c(secondaryContainer),
            onSecondaryContainer = c(onSecondaryContainer),
            tertiary = c(tertiary), onTertiary = c(onTertiary), tertiaryContainer = c(tertiaryContainer),
            onTertiaryContainer = c(onTertiaryContainer),
            background = c(background), onBackground = c(onBackground), surface = c(surface), onSurface = c(onSurface),
            surfaceVariant = c(surfaceVariant), onSurfaceVariant = c(onSurfaceVariant), surfaceTint = c(primary),
            inverseSurface = c(inverseSurface), inverseOnSurface = c(inverseOnSurface),
            error = c(error), onError = c(onError), errorContainer = c(errorContainer), onErrorContainer = c(onErrorContainer),
            outline = c(outline), outlineVariant = c(outlineVariant), scrim = Color.Black,
            surfaceBright = c(surfaceBright), surfaceContainer = c(surfaceContainer),
            surfaceContainerHigh = c(surfaceContainerHigh), surfaceContainerHighest = c(surfaceContainerHighest),
            surfaceContainerLow = c(surfaceContainerLow), surfaceContainerLowest = c(surfaceContainerLowest),
            surfaceDim = c(surfaceDim),
        )
    } else {
        lightColorScheme(
            primary = c(primary), onPrimary = c(onPrimary), primaryContainer = c(primaryContainer),
            onPrimaryContainer = c(onPrimaryContainer), inversePrimary = c(inversePrimary),
            secondary = c(secondary), onSecondary = c(onSecondary), secondaryContainer = c(secondaryContainer),
            onSecondaryContainer = c(onSecondaryContainer),
            tertiary = c(tertiary), onTertiary = c(onTertiary), tertiaryContainer = c(tertiaryContainer),
            onTertiaryContainer = c(onTertiaryContainer),
            background = c(background), onBackground = c(onBackground), surface = c(surface), onSurface = c(onSurface),
            surfaceVariant = c(surfaceVariant), onSurfaceVariant = c(onSurfaceVariant), surfaceTint = c(primary),
            inverseSurface = c(inverseSurface), inverseOnSurface = c(inverseOnSurface),
            error = c(error), onError = c(onError), errorContainer = c(errorContainer), onErrorContainer = c(onErrorContainer),
            outline = c(outline), outlineVariant = c(outlineVariant), scrim = Color.Black,
            surfaceBright = c(surfaceBright), surfaceContainer = c(surfaceContainer),
            surfaceContainerHigh = c(surfaceContainerHigh), surfaceContainerHighest = c(surfaceContainerHighest),
            surfaceContainerLow = c(surfaceContainerLow), surfaceContainerLowest = c(surfaceContainerLowest),
            surfaceDim = c(surfaceDim),
        )
    }
}
